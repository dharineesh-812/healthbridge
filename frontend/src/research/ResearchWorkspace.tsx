
import { useState } from "react";
import { Link, useSearchParams } from "react-router";
import { api, message } from "../account/client";
import { Button, ConfirmationDialog, Dialog, EmptyState, ErrorState, PageHeader, Pagination } from "../ui/primitives";
import { ProposalBuilder, ProposalFacts, ScopeInputs } from "./ProposalBuilder";
import { AuditList, QueryState, ResearchNotice, ResearchStatus, Scope, SummaryCards } from "./ResearchShared";
import { adminRoot, date, label, labels, post, root, useResearch, useResearchAction,
  type Audit, type Category, type Dataset, type Details, type Job, type Overview, type Page, type Project, type Revision, type Snapshot, type Summary } from "./client";
import "./research.css";

const statuses = ["DRAFT", "SUBMITTED", "CHANGES_REQUESTED", "APPROVED", "ACTIVE", "REJECTED", "SUSPENDED", "COMPLETED", "EXPIRED", "CANCELLED"];
const live = (status: string) => status === "ACTIVE" || status === "APPROVED";
const actionLink = "button button-outline";

export function ResearchProjects({ admin = false, mode = "projects" }: { admin?: boolean; mode?: string }) {
  const [status,setStatus] = useState("");
  const [search,setSearch] = useState("");
  const [page,setPage] = useState(0);
  const prefix = admin ? adminRoot : root;
  const projects = useResearch<Page<Project>>(prefix + "/projects" + (admin ? "" : "/me"),{ page,status,search });
  const stats = useResearch<Record<string,number>>(adminRoot + "/statistics",undefined,{ enabled:admin });
  const overview = useResearch<Overview>(root + "/overview",undefined,{ enabled:mode === "overview" });
  const [auditPage,setAuditPage] = useState(0);
  const audit = useResearch<Page<Audit>>(adminRoot + "/audit-events",{page:auditPage},{enabled:admin});
  const title = admin ? "Research administration" : mode === "overview" ? "Researcher dashboard" :
    mode === "datasets" ? "Research datasets" : mode === "analytics" ? "Research analytics" :
      mode === "cohorts" ? "Cohort management" : "Research projects";
  return <div className="research-layout">
    <PageHeader title={title} description={admin ? "Review research proposals and monitor consent, datasets, and exports." :
      "Manage research proposals and analyze approved aggregate datasets."}
      actions={admin ? <Link className={actionLink} to="/admin/accounts">Researcher verification</Link> :
        <Link className="button button-primary" to={root + "/projects/new"}>Create proposal</Link>} />
    <ResearchNotice />
    {mode === "overview" && <QueryState pending={overview.isPending} error={overview.error} retry={overview.refetch}>
      {overview.data && <dl className="research-metrics">{[
        ["Draft proposals",overview.data.projectCounts.DRAFT ?? 0],["Under review",overview.data.projectCounts.SUBMITTED ?? 0],
        ["Approved projects",overview.data.projectCounts.APPROVED ?? 0],["Active projects",overview.data.projectCounts.ACTIVE ?? 0],
        ["Available datasets",overview.data.availableDatasets],
      ].map(([name,value]) => <div className="surface" key={name}><dt>{name}</dt><dd>{value}</dd></div>)}</dl>}
    </QueryState>}
    {admin && <QueryState pending={stats.isPending} error={stats.error} retry={stats.refetch}>
      <dl className="research-metrics">{[
        ["Pending reviews","projects.SUBMITTED"],["Active projects","projects.ACTIVE"],["Suspended projects","projects.SUSPENDED"],
        ["Consent grants","consents.GRANTED"],["Completed dataset jobs","jobs.COMPLETED"],["CSV downloads","exports.downloaded"],
      ].map(([title,key]) => <div className="surface" key={key}><dt>{title}</dt><dd>{stats.data?.[key] ?? 0}</dd></div>)}</dl>
    </QueryState>}
    <section className="surface research-box">
      <h2>{["datasets","analytics","cohorts"].includes(mode) ? "Choose a project" : "Proposals and projects"}</h2>
      <div className="research-project-filters">
        <form onSubmit={event => {
          event.preventDefault(); setSearch(String(new FormData(event.currentTarget).get("search") ?? "").trim()); setPage(0);
        }} role="search">
          <label>Search projects<input type="search" name="search" maxLength={120} placeholder="Title, researcher, or institution" /></label>
          <Button type="submit">Search</Button>
        </form>
        <label>Project status<select value={status} onChange={event => { setStatus(event.target.value); setPage(0); }}>
          <option value="">All statuses</option>{statuses.map(item => <option key={item} value={item}>{label(item)}</option>)}
        </select></label>
      </div>
      <QueryState pending={projects.isPending} error={projects.error} retry={projects.refetch}>
        {projects.data?.items.length ? admin ? <div className="research-table-scroll"><table className="research-table" aria-label="Research proposals">
          <thead><tr><th scope="col">Project</th><th scope="col">Status</th><th scope="col">Institution</th><th scope="col">Revision</th></tr></thead>
          <tbody>{projects.data.items.map(item => <tr key={item.id}>
            <td><Link to={prefix + "/projects/" + item.id}>{item.title}</Link>
              <small>{item.researcher.institution} · Revision {item.version}</small></td>
            <td><ResearchStatus value={item.status} /></td><td>{item.researcher.institution}</td><td>{item.version}</td>
          </tr>)}</tbody>
        </table></div> : <ul className="research-list">{projects.data.items.map(item => <li key={item.id}>
          <Link to={prefix + "/projects/" + item.id}>{item.title}</Link> <ResearchStatus value={item.status} />
          <p>{item.researcher.institution} · Revision {item.version}</p>
        </li>)}</ul> : <EmptyState title="No research projects match this view" />}
        <Pagination page={page} next={projects.data?.hasNext} onPage={setPage} />
      </QueryState>
    </section>
    {mode === "overview" && overview.data && <section className="surface research-box">
      <h2>Recent research activity</h2><AuditList items={overview.data.activity} />
    </section>}
    {admin && <section className="surface research-box"><h2>Research audit</h2><QueryState pending={audit.isPending} error={audit.error} retry={audit.refetch}>
      <AuditList items={audit.data?.items ?? []} /><Pagination page={auditPage} next={audit.data?.hasNext} onPage={setAuditPage} />
    </QueryState></section>}
  </div>;
}

export function ResearchProjectPage({ id, admin = false, edit = false }: { id: string; admin?: boolean; edit?: boolean }) {
  const query = useResearch<Details>((admin ? adminRoot : root) + "/projects/" + id);
  return <QueryState pending={query.isPending} error={query.error} retry={query.refetch}>
    {query.data && (edit ? <ProposalBuilder key={id + query.data.project.version} current={query.data} /> :
      <ProjectDetail key={id} data={query.data} admin={admin} />)}
  </QueryState>;
}

function ProjectDetail({ data, admin }: { data: Details; admin: boolean }) {
  const { project,revision } = data;
  const prefix = (admin ? adminRoot : root) + "/projects/" + project.id;
  const [search] = useSearchParams();
  const [pending,setPending] = useState("");
  const [reviewAction,setReviewAction] = useState("");
  const [cohort,setCohort] = useState<Summary>();
  const [historyPage,setHistoryPage] = useState(0);
  const [activityPage,setActivityPage] = useState(0);
  const [datasetPage,setDatasetPage] = useState(0);
  const history = useResearch<Page<Revision>>(prefix + "/versions",{page:historyPage});
  const activity = useResearch<Page<Audit>>(admin ? adminRoot + "/audit-events" : prefix + "/activity",
    { page:activityPage,...(admin ? {projectId:project.id} : {}) });
  const datasetList = useResearch<Page<Dataset>>(prefix + "/datasets",{page:datasetPage},{refresh:4000});
  const participation = useResearch<Summary>(prefix + "/participation-summary",undefined,{enabled:admin || live(project.status),refresh:10000});
  const mutation = useResearchAction((action: string) => post(prefix + "/" + action,{expectedVersion:project.version}));
  const preview = useResearchAction((action: string) => post<Summary>(prefix + "/" + action),setCohort);
  const generate = useResearchAction(() => post<Job>(prefix + "/datasets/generate"));
  const lastJob = useResearch<Job>(root + "/dataset-jobs/" + (generate.data?.dataset.id ?? ""),undefined,
    {enabled: !admin && !!generate.data,refresh:2500});
  const approval = revision.reviews.find(review => review.decision === "APPROVED");
  const canEdit = ["DRAFT","CHANGES_REQUESTED","REJECTED","APPROVED","ACTIVE"].includes(project.status);
  return <div className="research-layout">
    <PageHeader title={project.title} description={project.researcher.name + " · " + project.researcher.institution + " · " + project.researcher.domain}
      actions={<ResearchStatus value={project.status} />} />
    <ResearchNotice />
    {search.has("submission") && <ErrorState message="The draft was saved. Submit it from this page when you are ready." />}
    <section className="surface research-box"><h2>Proposal and scope</h2>
      <p>Revision {revision.version} · {project.end ? "Study ends " + date(project.end) : "Awaiting an approved study period"}</p>
      <ProposalFacts proposal={revision.proposal} />
      {approval && <div><strong>Approved categories</strong><Scope value={approval.categories} />
        <p>{approval.exportAllowed ? "Aggregate CSV may be exported with participant permission." : "Exports are disabled."}</p></div>}
      {revision.reviews.map(review => <p key={review.decision}><strong>{label(review.decision)}</strong> · {date(review.reviewedAt)} · {review.notes}</p>)}
      {admin ? <div className="research-actions">
        {project.status === "SUBMITTED" && <>
          <Button variant="primary" onClick={() => setReviewAction("approve")}>Approve</Button>
          <Button onClick={() => setReviewAction("request-changes")}>Request changes</Button>
          <Button variant="danger" onClick={() => setReviewAction("reject")}>Reject</Button>
        </>}
        {live(project.status) && <Button variant="danger" onClick={() => setReviewAction("suspend")}>Suspend</Button>}
      </div> : <div className="research-actions">
        {canEdit && <Link className={actionLink} to={prefix + "/edit"}>Revise proposal</Link>}
        {project.status === "DRAFT" && <Button variant="primary" onClick={() => setPending("submit")}>Submit proposal</Button>}
        {live(project.status) && <Button onClick={() => setPending("complete")}>Complete study</Button>}
        {["DRAFT","SUBMITTED","CHANGES_REQUESTED","ACTIVE","APPROVED"].includes(project.status) &&
          <Button variant="danger" onClick={() => setPending("cancel")}>Cancel project</Button>}
      </div>}
      {mutation.isError && <ErrorState message={message(mutation.error)} />}
    </section>
    {(admin || live(project.status)) && <section className="surface research-box"><h2>Cohort and participation</h2>
      <p>Counts are shown in bands. Small cohorts are suppressed. Eligibility never exposes a patient list.</p>
      <QueryState pending={participation.isPending} error={participation.error} retry={participation.refetch}>
        {(cohort || participation.data) && <SummaryCards summary={participation.data ?? cohort!} />}
      </QueryState>
      {!admin && <div className="research-actions"><Button disabled={preview.isPending}
        onClick={() => preview.mutate("cohort/preview")}>Preview eligible cohort</Button>
        {project.status === "APPROVED" && <Button variant="primary" disabled={preview.isPending}
          onClick={() => setPending("recruitment/start")}>Start recruitment</Button>}</div>}
      {preview.isError && <ErrorState message={message(preview.error)} />}
    </section>}
    <section className="surface research-box"><h2>Dataset versions</h2>
      {!admin && project.status === "ACTIVE" && <Button variant="primary" disabled={generate.isPending || lastJob.data?.status === "RUNNING"
        || lastJob.data?.status === "PENDING"} onClick={() => generate.mutate()}>
        {datasetList.data?.items.some(dataset => dataset.status === "INVALIDATED") ? "Regenerate dataset" : "Generate dataset"}
      </Button>}
      {generate.isError && <ErrorState message={message(generate.error)} />}
      {(lastJob.data || generate.data) && <p role="status">Generation {label((lastJob.data ?? generate.data)!.status)}
        {(lastJob.data ?? generate.data)!.failureCode && " · " + label((lastJob.data ?? generate.data)!.failureCode!)}</p>}
      <QueryState pending={datasetList.isPending} error={datasetList.error} retry={datasetList.refetch}>
        {datasetList.data?.items.length ? <DatasetList items={datasetList.data.items} admin={admin} /> :
          <EmptyState title="No dataset versions yet" />}
        <Pagination page={datasetPage} next={datasetList.data?.hasNext} onPage={setDatasetPage} />
      </QueryState>
    </section>
    <div className="research-pairs">
      <section className="surface research-box"><h2>Revision history</h2>
        <QueryState pending={history.isPending} error={history.error} retry={history.refetch}>
          {history.data?.items.map(item => <details key={item.version}>
            <summary>Revision {item.version} · {date(item.createdAt)}</summary><ProposalFacts proposal={item.proposal} />
            {item.reviews.map(review => <p key={review.decision}>{label(review.decision)} · {review.notes}</p>)}
          </details>)}
          <Pagination page={historyPage} next={history.data?.hasNext} onPage={setHistoryPage} />
        </QueryState>
      </section>
      <section className="surface research-box"><h2>Project activity</h2>
        <QueryState pending={activity.isPending} error={activity.error} retry={activity.refetch}>
          <AuditList items={activity.data?.items ?? []} /><Pagination page={activityPage} next={activity.data?.hasNext} onPage={setActivityPage} />
        </QueryState>
      </section>
    </div>
    {pending && <ConfirmationDialog title={pending === "recruitment/start" ? "Start recruitment?" : label(pending) + " project?"}
      description={pending === "recruitment/start" ? "Eligible synthetic participants receive one voluntary invitation for this revision." :
        pending === "submit" ? "An administrator will review the proposal scope." : "Existing datasets will no longer be available."}
      action={pending === "recruitment/start" ? "Confirm recruitment" : label(pending) + " project"} danger={pending === "cancel"}
      onClose={() => setPending("")} onConfirm={() => {
        if (pending === "recruitment/start") preview.mutate(pending);
        else mutation.mutate(pending);
        setPending("");
      }} />}
    {reviewAction && <ReviewDialog data={data} action={reviewAction} close={() => setReviewAction("")} />}
  </div>;
}

function ReviewDialog({ data, action, close }: { data: Details; action: string; close: () => void }) {
  const [scope,setScope] = useState<Category[]>([]);
  const [allow,setAllow] = useState(false);
  const [notes,setNotes] = useState("");
  const request = useResearchAction(() => post(adminRoot + "/projects/" + data.project.id + "/" + action,
    { expectedVersion:data.project.version,categories:scope,exportAllowed:allow,notes }),close);
  const approving = action === "approve";
  return <Dialog title={label(action.replaceAll("-"," ")) + " proposal"} close={close}>
    <p>Record the educational review decision and the reason for it.</p>
    <form className="research-layout" onSubmit={event => { event.preventDefault(); request.mutate(); }}>
      {approving && <ScopeInputs options={data.revision.proposal.categories} selected={scope} change={setScope} />}
      {approving && data.revision.proposal.exportRequested && <label className="research-checkbox">
        <input type="checkbox" checked={allow} onChange={event => setAllow(event.target.checked)} />Allow aggregate CSV with patient permission
      </label>}
      <label>Review notes (required)<textarea required maxLength={1500} value={notes} onChange={event => setNotes(event.target.value)} /></label>
      {request.isError && <ErrorState message={message(request.error)} />}
      <Button variant={action === "suspend" || action === "reject" ? "danger" : "primary"} type="submit"
        disabled={request.isPending || !notes.trim() || approving && !scope.length}>Confirm {action.replaceAll("-"," ")}</Button>
    </form>
  </Dialog>;
}

function DatasetList({ items,admin }: { items: Dataset[]; admin: boolean }) {
  return <ul className="research-list">{items.map(dataset => <li key={dataset.id}>
    <strong>Dataset version {dataset.datasetVersion}</strong> <ResearchStatus value={dataset.status} />
    <p>Proposal revision {dataset.projectVersion} · Generated {date(dataset.generatedAt)} · Expires {date(dataset.expiresAt)}</p>
    <Scope value={dataset.categories} />
    {!admin && dataset.status === "AVAILABLE" && <Link className={actionLink} to={root + "/datasets/" + dataset.id}>View analytics</Link>}
  </li>)}</ul>;
}

export function ResearchAnalytics({ id }: { id: string }) {
  const [dimension,setDimension] = useState<Category | "">("");
  const [downloaded,setDownloaded] = useState(false);
  const [confirm,setConfirm] = useState(false);
  const metadata = useResearch<Dataset>(root + "/datasets/" + id);
  const available = metadata.data?.status === "AVAILABLE";
  const analytics = useResearch<Snapshot>(root + "/datasets/" + id + "/analytics",dimension ? {category:dimension} : undefined,
    {enabled:available,refresh:15000});
  const download = useResearchAction(async () => {
    const ticket = await post<{id:string}>(root + "/datasets/" + id + "/exports");
    const response = await api.get<Blob>(root + "/exports/" + ticket.id + "/download",{responseType:"blob"});
    const url = URL.createObjectURL(response.data);
    const link = document.createElement("a");
    link.href = url; link.download = "healthbridge-synthetic-research.csv"; link.click();
    window.setTimeout(() => URL.revokeObjectURL(url),1000);
  },() => setDownloaded(true));
  return <div className="research-layout">
    <PageHeader title="Research analytics" />
    <ResearchNotice />
    <QueryState pending={metadata.isPending} error={metadata.error} retry={metadata.refetch}>
      {metadata.data && <section className="surface research-box"><h2>Dataset version {metadata.data.datasetVersion}</h2>
        <ResearchStatus value={metadata.data.status} />
        <p>Generated {date(metadata.data.generatedAt)} · Expires {date(metadata.data.expiresAt)}</p>
        <Scope value={metadata.data.categories} />
        <Link to={root + "/projects/" + metadata.data.projectId}>Return to research project</Link>
        {available && <>
          <label>Analytics dimension<select value={dimension} onChange={event => setDimension(event.target.value as Category | "")}>
            <option value="">All approved dimensions</option>
            {metadata.data.categories.map(category => <option key={category} value={category}>{labels[category]}</option>)}
          </select></label>
          {metadata.data.exportAllowed && <Button variant="primary" disabled={download.isPending} onClick={() => setConfirm(true)}>Export aggregate CSV</Button>}
        </>}
        {downloaded && <p role="status">CSV download started.</p>}{download.isError && <ErrorState message={message(download.error)} />}
      </section>}
    </QueryState>
    {available && <QueryState pending={analytics.isPending} error={analytics.error} retry={analytics.refetch}>
      {analytics.data && <>
        <p>{analytics.data.disclosure} Participant count {analytics.data.participantBand ?? "suppressed"}.</p>
        {analytics.data.charts.map(chart => <section className="surface research-box" key={chart.category}>
          <h2>{labels[chart.category]}</h2>
          {chart.suppressed ? <EmptyState title="Results suppressed for privacy" detail="This distribution includes a group below the release threshold." /> :
            <ul className="research-chart">{chart.cells.map(cell => {
              const scale = Math.max(...chart.cells.map(entry => Number(entry.countBand.split("–")[0])));
              return <li className="research-bar" key={cell.label}>
                <span className="research-bar-label">{cell.label.includes("_") ? label(cell.label) : cell.label}</span>
                <span className="research-track" aria-hidden="true"><span style={{width: (100 * Number(cell.countBand.split("–")[0]) / scale) + "%"}} /></span>
                <strong>{cell.countBand}</strong>
              </li>;
            })}</ul>}
        </section>)}
      </>}
    </QueryState>}
    {confirm && <ConfirmationDialog title="Export this aggregate dataset?" description="The CSV contains synthetic count bands. Keep it within the approved research purpose and retention period."
      action="Download CSV" onClose={() => setConfirm(false)} onConfirm={() => { setConfirm(false); download.mutate(); }} />}
  </div>;
}
