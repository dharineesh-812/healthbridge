
import { useState, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, message, splitIdentity } from "../account/client";
import { Button, ConfirmationDialog, EmptyState, ErrorState, LoadingState, PageHeader, Pagination, SectionHeader, StatusBadge } from "../ui/primitives";
import "./operations.css";

const root = "/admin/system";
const names: Record<string,string> = {postgres:"PostgreSQL",redis:"Redis",rabbitmq:"RabbitMQ",minio:"MinIO"};
const words = (value: string) => value.toLowerCase().replaceAll("_"," ").replace(/^./, first => first.toUpperCase());
const time = (value: string) => new Date(value).toLocaleString();
type Page<T> = { items: T[]; page: number; hasNext: boolean };
type Event = { id: string; type: string; aggregate: string; state: string; attempts: number; createdAt: string; error?: string };
type Failure = { id: string; type: string; source: string; attempts: number; failedAt: string; reason: string; replayable: boolean };
type Totals = { states: Record<string,number>; oldestPendingSeconds: number; deadLetters: Record<string,number> };
type Cache = { hits: number; misses: number; failures: number; bypassed: number; hitRatio: number };
type Job = { kind: string; status: string; count: number };
type Metric = { name: string; tags: Record<string,string>; values: Record<string,number> };
type IdentityOperations = { oauth:string; mysql:string; pending:number; published:number; loginFailures:number; tokenFailures:number; loginMeanMs:number; tokenMeanMs:number };

function useOperations<T>(path: string, page?: number) {
  return useQuery({queryKey:["operations",path,page],
    queryFn:async ({signal}) => (await api.get<T>(root+path,{params:page===undefined ? undefined : {page},signal})).data,
    refetchInterval:15000,retry:false});
}
function Status({ value }: { value: string }) {
  const tone=["UP","PUBLISHED","COMPLETED","AVAILABLE","APPROVED"].includes(value) ? "success" :
    ["FAILED","DOWN","CANCELLED"].includes(value) ? "danger" : ["PROCESSING","RUNNING","PENDING","REQUESTED"].includes(value) ? "warning" : "neutral";
  return <StatusBadge tone={tone}>{words(value)}</StatusBadge>;
}
function DataState({ pending,error,retry,children }: { pending:boolean; error:unknown; retry:()=>unknown; children:ReactNode }) {
  if (pending) return <LoadingState label="Loading operations…" />;
  return error ? <ErrorState message={message(error)} retry={() => void retry()} /> : <>{children}</>;
}

export function SystemOperations() {
  const [outboxPage,setOutboxPage]=useState(0);
  const [failedPage,setFailedPage]=useState(0);
  const [selected,setSelected]=useState<Failure>();
  const cacheClient=useQueryClient();
  const health=useOperations<Record<string,string>>("/health");
  const identity=useQuery({queryKey:["operations","identity"],enabled:splitIdentity,retry:false,refetchInterval:15000,
    queryFn:async ({signal}) => (await api.get<IdentityOperations>("/auth/admin/operations",{signal})).data});
  const outbox=useOperations<Totals>("/outbox/statistics");
  const cache=useOperations<Cache>("/cache/statistics");
  const jobs=useOperations<Job[]>("/jobs");
  const events=useOperations<Page<Event>>("/outbox",outboxPage);
  const failed=useOperations<Page<Failure>>("/events/failed",failedPage);
  const metrics=useOperations<Metric[]>("/metrics");
  const replay=useMutation({mutationFn:(event:Failure) => api.post(root+"/events/"+event.id+"/replay"),
    onSuccess: () => { setSelected(undefined); void cacheClient.invalidateQueries({queryKey:["operations"]}); }});
  const degraded=(health.data && Object.values(health.data).some(state => state==="DOWN")) || (splitIdentity && identity.isError);
  const seen=metrics.data?.filter(metric => metric.name==="healthbridge.events.consumer") ?? [];
  const value=(outcome:string) => seen.filter(metric => metric.tags.outcome===outcome)
    .reduce((count,metric) => count+(metric.values.count ?? 0),0);
  const identityCount=(outcomes:string[]) => (metrics.data ?? [])
    .filter(metric=>metric.name==="healthbridge.identity.projection" && outcomes.includes(metric.tags.outcome))
    .reduce((count,metric)=>count+(metric.values.count ?? 0),0);
  return <div className="operations-layout">
    <PageHeader title="System operations" description="Monitor service health, background work, and event delivery." />
    {degraded && <div className="operations-warning" role="status">Some services are degraded. Eligible reads use the database while queued work waits for recovery.</div>}
    <section className="surface operations-panel"><SectionHeader title="Service health" />
      <DataState pending={health.isPending} error={health.error} retry={health.refetch}>
        <dl className="operations-stats">{Object.entries(health.data ?? {}).map(([service,status]) => <div key={service}>
          <dt>{service==="application" && splitIdentity ? "Core service" : names[service] ?? words(service)}</dt>
          <dd><Status value={status} /></dd></div>)}
          {splitIdentity && <>
            <div><dt>OAuth service</dt><dd><Status value={identity.data?.oauth ?? (identity.isError ? "DOWN" : "PENDING")} /></dd></div>
            <div><dt>MySQL</dt><dd><Status value={identity.data?.mysql ?? (identity.isError ? "UNAVAILABLE" : "PENDING")} /></dd></div>
          </>}
        </dl>
      </DataState>
    </section>
    {splitIdentity && <section className="surface operations-panel"><SectionHeader title="Identity operations" />
      <DataState pending={identity.isPending} error={identity.error} retry={identity.refetch}>
        {identity.data && <dl className="operations-stats">
          <div><dt>Pending identity events</dt><dd>{identity.data.pending}</dd></div>
          <div><dt>Published identity events</dt><dd>{identity.data.published}</dd></div>
          <div><dt>Processed identity events this runtime</dt><dd>{identityCount(["processed"])}</dd></div>
          <div><dt>Identity processing failures</dt><dd>{identityCount(["failed","invalid"])}</dd></div>
          <div><dt>Identity dead letters</dt><dd>{outbox.data?.deadLetters["identity-projection"] ?? "Unavailable"}</dd></div>
          <div><dt>Login failures</dt><dd>{identity.data.loginFailures}</dd></div>
          <div><dt>Token failures</dt><dd>{identity.data.tokenFailures}</dd></div>
          <div><dt>Mean login latency</dt><dd>{identity.data.loginMeanMs.toFixed(1)} ms</dd></div>
          <div><dt>Mean token latency</dt><dd>{identity.data.tokenMeanMs.toFixed(1)} ms</dd></div>
        </dl>}
      </DataState>
    </section>}
    <div className="operations-pair">
      <section className="surface operations-panel"><SectionHeader title="Outbox and messaging" />
        <DataState pending={outbox.isPending || metrics.isPending} error={outbox.error ?? metrics.error} retry={() => {void outbox.refetch();void metrics.refetch();}}>
          {outbox.data && <dl className="operations-stats">
            <div><dt>Pending</dt><dd>{outbox.data.states.PENDING ?? 0}</dd></div>
            <div><dt>Processing</dt><dd>{outbox.data.states.PROCESSING ?? 0}</dd></div>
            <div><dt>Published</dt><dd>{outbox.data.states.PUBLISHED ?? 0}</dd></div>
            <div><dt>Failed publication</dt><dd>{outbox.data.states.FAILED ?? 0}</dd></div>
            <div><dt>Oldest pending</dt><dd>{outbox.data.oldestPendingSeconds}s</dd></div>
            <div><dt>Processed this runtime</dt><dd>{value("processed")}</dd></div>
            <div><dt>Retried this runtime</dt><dd>{value("retry")}</dd></div>
            <div><dt>Broker dead letters</dt><dd>{Object.keys(outbox.data.deadLetters).length ?
              Object.values(outbox.data.deadLetters).reduce((a,b) => a+b,0) : "Unavailable"}</dd></div>
          </dl>}
        </DataState>
      </section>
      <section className="surface operations-panel"><SectionHeader title="Cache and background jobs" />
        <DataState pending={cache.isPending} error={cache.error} retry={cache.refetch}>
          {cache.data && <dl className="operations-stats">
            <div><dt>Hit ratio</dt><dd>{(cache.data.hitRatio*100).toFixed(1)}%</dd></div>
            <div><dt>Hits</dt><dd>{cache.data.hits}</dd></div><div><dt>Misses</dt><dd>{cache.data.misses}</dd></div>
            <div><dt>Failures</dt><dd>{cache.data.failures}</dd></div><div><dt>Bypassed</dt><dd>{cache.data.bypassed}</dd></div>
          </dl>}
        </DataState>
        <DataState pending={jobs.isPending} error={jobs.error} retry={jobs.refetch}>
          <ul className="operations-list">{jobs.data?.map(job => <li key={job.kind+job.status}>
            <strong>{words(job.kind)}</strong><Status value={job.status} /><span>{job.count}</span></li>)}</ul>
        </DataState>
      </section>
    </div>
    <section className="surface operations-panel"><SectionHeader title="Failed events" />
      <DataState pending={failed.isPending} error={failed.error} retry={failed.refetch}>
        {failed.data?.items.length ? <ul className="operations-list">{failed.data.items.map(event => <li key={event.id+event.source}>
          <div><strong>{event.type}</strong><small>{words(event.reason)} · {event.source} · {time(event.failedAt)}</small></div>
          <span>{event.attempts} attempts</span>
          {event.replayable && <Button onClick={() => {replay.reset();setSelected(event);}}>Review replay</Button>}
        </li>)}</ul> : <EmptyState title="No unresolved event failures" />}
        <Pagination page={failedPage} next={failed.data?.hasNext} onPage={setFailedPage} />
      </DataState>
    </section>
    <section className="surface operations-panel"><SectionHeader title="Recent outbox activity" />
      <DataState pending={events.isPending} error={events.error} retry={events.refetch}>
        {events.data?.items.length ? <ul className="operations-list">{events.data.items.map(event => <li key={event.id}>
          <div><strong>{event.type}</strong><small>{event.aggregate} · {time(event.createdAt)}{event.error && " · "+words(event.error)}</small></div>
          <Status value={event.state} /><span>{event.attempts} attempts</span>
        </li>)}</ul> : <EmptyState title="No outbox events yet" />}
        <Pagination page={outboxPage} next={events.data?.hasNext} onPage={setOutboxPage} />
      </DataState>
    </section>
    {selected && <ConfirmationDialog title="Replay this event?" description="HealthBridge checks the current business state before accepting a replay. Previously completed processing is preserved."
      action="Replay event" busy={replay.isPending} error={replay.isError ? message(replay.error) : undefined}
      onClose={() => setSelected(undefined)} onConfirm={() => replay.mutate(selected)} />}
    {replay.isSuccess && <p role="status">The event was queued for replay.</p>}
  </div>;
}
