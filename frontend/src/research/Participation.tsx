
import { useState } from "react";
import { Link } from "react-router";
import { message } from "../account/client";
import { Button, ConfirmationDialog, Dialog, EmptyState, ErrorState, PageHeader, Pagination, SuccessToast } from "../ui/primitives";
import { ScopeInputs } from "./ProposalBuilder";
import { AuditList, QueryState, ResearchNotice, ResearchStatus, Scope } from "./ResearchShared";
import { date, post, root, useResearch, useResearchAction, type Audit, type Category, type Page, type Participation } from "./client";
import "./research.css";

type Action = "grant" | "decline" | "withdraw";
export function ResearchParticipation({ requestId }: { requestId?: string }) {
  const [tab,setTab] = useState("Pending requests");
  const [page,setPage] = useState(0);
  const [selection,setSelection] = useState<{action:Action; item:Participation}>();
  const [history,setHistory] = useState<Participation>();
  const [notice,setNotice] = useState("");
  const requests = tab === "Pending requests";
  const list = useResearch<Page<Participation>>(root + (requests ? "/consent-requests/me" : "/consents/me"),
    {page,...(requests || tab === "Participation history" ? {} : {status:tab === "Active consents" ? "GRANTED" :
      tab === "Declined requests" ? "DECLINED" : "WITHDRAWN"}),...(requests ? {status:"PENDING"} : {})},{refresh:15000});
  const single = useResearch<Participation>(root + "/consent-requests/" + (requestId ?? ""),undefined,{enabled:!!requestId});
  const historyFetch = useResearch<Page<Audit>>(root + "/consents/" + (history?.id ?? "") + "/history",undefined,{enabled:!!history});
  const historyOnly = tab === "Participation history";
  const shown = list.data?.items ?? [];
  const go = (action:Action,item:Participation) => { setNotice(""); setSelection({action,item}); };
  function saved(item: Participation, action: Action) {
    setSelection(undefined);
    setPage(0);
    setNotice(action === "grant" ? "Consent recorded. Your receipt is available." :
      action === "decline" ? "Participation declined." : "Consent withdrawn.");
    if (action === "grant" || action === "withdraw") setHistory(item);
    setTab(action === "grant" ? "Active consents" : action === "decline" ? "Declined requests" : "Withdrawn consents");
  }
  function card(item: Participation, invitation: boolean) {
    return <article key={item.id} className="surface research-box">
      <h2>{item.title}</h2><ResearchStatus value={item.status} />
      <ParticipationFacts item={item} />
      <div className="research-actions">
        {invitation && item.status === "PENDING" && <>
          <Button onClick={() => go("grant",item)}>Review and grant consent</Button>
          <Button onClick={() => go("decline",item)}>Decline participation</Button>
        </>}
        {!invitation && <Button onClick={() => setHistory(item)}>View consent receipt</Button>}
        {!invitation && item.status === "GRANTED" && <Button variant="danger" onClick={() => go("withdraw",item)}>Withdraw consent</Button>}
      </div>
    </article>;
  }
  return <div className="research-layout">
    <PageHeader title="Research participation" description="Review invitations, see what you have authorized, or withdraw consent."
      actions={requestId && <Link className="button button-outline" to="/research/participation">All research participation</Link>} />
    <ResearchNotice />
    <SuccessToast text={notice} />
    {requestId ? <QueryState pending={single.isPending} error={single.error} retry={single.refetch}>
      {single.data && card(single.data,true)}
    </QueryState> : <>
      <nav className="research-actions" aria-label="Participation views">
        {["Pending requests","Active consents","Declined requests","Withdrawn consents","Participation history"].map(option =>
          <Button key={option} aria-pressed={tab === option} onClick={() => { setTab(option); setPage(0); }}>{option}</Button>)}
      </nav>
      <section aria-label={tab}><QueryState pending={list.isPending} error={list.error} retry={list.refetch}>
        {shown.map(item => card(item,requests && !historyOnly))}
        {shown.length === 0 && <EmptyState title="Nothing to show in this view" />}
        <Pagination page={page} next={list.data?.hasNext} onPage={setPage} />
      </QueryState></section>
    </>}
    {selection && <ConsentDecision key={selection.item.id + selection.action} {...selection}
      close={() => setSelection(undefined)} saved={item => saved(item,selection.action)} />}
    {history && <Dialog title="Consent receipt and access history" close={() => setHistory(undefined)}>
      <h3>{history.title}</h3><ResearchStatus value={history.status} /><ParticipationFacts item={history} />
      <p>Decision recorded {date(history.decidedAt)}{history.withdrawnAt && " · Withdrawn " + date(history.withdrawnAt)}</p>
      <h3>Research activity involving this consent</h3>
      <QueryState pending={historyFetch.isPending} error={historyFetch.error} retry={historyFetch.refetch}>
        <AuditList items={historyFetch.data?.items ?? []} />
      </QueryState>
    </Dialog>}
  </div>;
}

function ParticipationFacts({ item }: { item: Participation }) {
  return <>
    <dl className="research-facts">
      <div><dt>Researcher and institution</dt><dd>{item.researcher.name} · {item.researcher.institution}</dd></div>
      <div><dt>Approved purpose</dt><dd>{item.purpose}</dd></div>
      <div><dt>Participation period</dt><dd>Study ends {date(item.projectEndsAt)} · This item expires {date(item.expiresAt)}</dd></div>
      <div><dt>Retention and export</dt><dd>Up to {item.retentionDays} days per dataset · {item.exportAllowed ? "Aggregate CSV permitted with consent" : "No exports"}</dd></div>
    </dl>
    <p>Proposal revision {item.version}</p><Scope value={item.categories} />
  </>;
}

function ConsentDecision({ action,item,close,saved }: { action: Action; item: Participation; close: () => void; saved: (item: Participation) => void }) {
  const [scope,setScope] = useState<Category[]>([]);
  const [confirmed,setConfirmed] = useState(false);
  const [exportAllowed,setExport] = useState(false);
  const path = action === "withdraw" ? "/consents/" : "/consent-requests/";
  const send = useResearchAction(() => post<Participation>(root + path + item.id + "/" + action,
    action === "grant" ? {categories:scope,confirmed,exportAllowed} : undefined),saved);
  if (action === "grant") return <Dialog title="Review research consent" close={close}>
    <ParticipationFacts item={item} />
    <p>You may withdraw later. Files already downloaded may remain outside HealthBridge’s control.</p>
    <form className="research-layout" onSubmit={event => { event.preventDefault(); send.mutate(); }}>
      <ScopeInputs options={item.categories} selected={scope} change={setScope} />
      {item.exportAllowed && <label className="research-checkbox"><input type="checkbox" checked={exportAllowed}
        onChange={event => setExport(event.target.checked)} />Allow use in aggregate CSV exports</label>}
      <label className="research-checkbox"><input type="checkbox" checked={confirmed}
        onChange={event => setConfirmed(event.target.checked)} />I voluntarily agree to the selected scope</label>
      {send.isError && <ErrorState message={message(send.error)} />}
      <Button type="submit" disabled={!confirmed || !scope.length || send.isPending}>Confirm consent</Button>
    </form>
  </Dialog>;
  return <ConfirmationDialog title={action === "withdraw" ? "Withdraw research consent?" : "Decline research participation?"}
    description={action === "withdraw" ?
      "Future datasets will exclude your information. Affected datasets will be invalidated. Previously downloaded files may remain outside HealthBridge’s control." :
      "Your information will be excluded from this study. Declining does not affect your care."}
    action={action === "withdraw" ? "Confirm withdrawal" : "Confirm decline"} danger={action === "withdraw"}
    busy={send.isPending} error={send.isError ? message(send.error) : undefined} onClose={close} onConfirm={() => send.mutate()} />;
}
