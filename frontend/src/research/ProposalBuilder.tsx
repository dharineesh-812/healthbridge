
import { useState } from "react";
import { Link, useNavigate } from "react-router";
import { api, message } from "../account/client";
import { Button, ConfirmationDialog, ErrorState, PageHeader, StepIndicator } from "../ui/primitives";
import { ResearchNotice, Scope } from "./ResearchShared";
import { categories, labels, label, regions, root, useResearchAction, post, type Category, type Details, type Proposal } from "./client";

const steps = ["Research information", "Objectives and purpose", "Data categories", "Cohort criteria", "Retention and privacy", "Preview"];
const empty: Proposal = {
  title: "", description: "", objectives: "", purpose: "", outcomes: "", privacy: "", categories: [],
  criteria: { minAge: null, maxAge: null, region: null }, durationDays: 30, retentionDays: 14, exportRequested: false,
};
export function ScopeInputs({ options, selected, change }: {
  options: Category[]; selected: Category[]; change: (value: Category[]) => void;
}) {
  return <fieldset className="research-checks"><legend>Data categories</legend>{options.map(item => <label key={item}>
    <input type="checkbox" checked={selected.includes(item)} onChange={event =>
      change(event.target.checked ? [...selected, item] : selected.filter(value => value !== item))} />{labels[item]}
  </label>)}</fieldset>;
}
export function ProposalFacts({ proposal }: { proposal: Proposal }) {
  return <>
    <dl className="research-facts">
      <div><dt>Research description</dt><dd>{proposal.description}</dd></div>
      <div><dt>Research objectives</dt><dd>{proposal.objectives}</dd></div>
      <div><dt>Intended data usage</dt><dd>{proposal.purpose}</dd></div>
      <div><dt>Expected outcomes</dt><dd>{proposal.outcomes}</dd></div>
      <div><dt>Cohort criteria</dt><dd>Ages {proposal.criteria.minAge ?? 18}–{proposal.criteria.maxAge ?? "any"} · {proposal.criteria.region ? label(proposal.criteria.region) : "All fixture regions"}</dd></div>
      <div><dt>Duration and retention</dt><dd>{proposal.durationDays} study days · {proposal.retentionDays} retention days</dd></div>
      <div><dt>Export request</dt><dd>{proposal.exportRequested ? "Aggregate CSV requested" : "No export requested"}</dd></div>
      <div><dt>Privacy considerations</dt><dd>{proposal.privacy}</dd></div>
    </dl>
    <strong>Requested categories</strong><Scope value={proposal.categories} />
  </>;
}

export function ProposalBuilder({ current }: { current?: Details }) {
  const [proposal,setProposal] = useState<Proposal>(current?.revision.proposal ?? empty);
  const [step,setStep] = useState(0);
  const [confirm,setConfirm] = useState(false);
  const [validation,setValidation] = useState("");
  const navigate = useNavigate();
  const save = useResearchAction(async (submit: boolean) => {
    const details = current ?
      (await api.put<Details>(root + "/projects/" + current.project.id, { expectedVersion: current.project.version, proposal })).data :
      await post<Details>(root + "/projects",proposal);
    if (submit) {
      try {
        await post(root + "/projects/" + details.project.id + "/submit", { expectedVersion: details.project.version });
      } catch {
        void navigate(root + "/projects/" + details.project.id + "?submission=retry");
        return;
      }
    }
    void navigate(root + "/projects/" + details.project.id);
  });
  const patch = <K extends keyof Proposal>(key: K,value: Proposal[K]) => setProposal(old => ({ ...old, [key]: value }));
  const textField = (key: "title" | "description" | "objectives" | "purpose" | "outcomes" | "privacy", name: string) =>
    <label>{name} (required){key === "title" ? <input value={proposal.title} maxLength={150}
      onChange={event => patch(key,event.target.value)} /> : <textarea value={proposal[key]} maxLength={2000}
      onChange={event => patch(key,event.target.value)} />}</label>;
  const age = (key: "minAge" | "maxAge", name: string) => <label>{name}<input type="number" min={18} max={100}
    value={proposal.criteria[key] ?? ""} onChange={event => patch("criteria",{
      ...proposal.criteria,[key]: event.target.value === "" ? null : Number(event.target.value),
    })} /></label>;
  function valid(index: number) {
    if (index === 0) return !!(proposal.title.trim() && proposal.description.trim());
    if (index === 1) return !!(proposal.objectives.trim() && proposal.purpose.trim() && proposal.outcomes.trim());
    if (index === 2) return proposal.categories.length > 0;
    if (index === 3) {
      const { minAge, maxAge } = proposal.criteria;
      return [minAge,maxAge].every(value => value === null || Number.isInteger(value) && value >= 18 && value <= 100) &&
        (minAge === null || maxAge === null || minAge <= maxAge);
    }
    return !!proposal.privacy.trim() && Number.isInteger(proposal.durationDays) && Number.isInteger(proposal.retentionDays) &&
      proposal.durationDays >= 1 && proposal.durationDays <= 180 && proposal.retentionDays >= 1 && proposal.retentionDays <= 90;
  }
  function next() {
    if (!valid(step)) { setValidation("Complete the required information and check the permitted ranges."); return; }
    setValidation("");
    setStep(step + 1);
  }
  return <div className="research-layout">
    <PageHeader title={current ? "Revise research proposal" : "Create research proposal"}
      actions={<Link className="button button-outline" to={current ? root + "/projects/" + current.project.id : root + "/projects"}>Back</Link>} />
    <ResearchNotice />
    <StepIndicator steps={steps} current={step} label="Proposal progress" />
    <section className="surface research-box"><h2>{steps[step]}</h2>
      <form onSubmit={event => { event.preventDefault(); if (step < 5) next(); }}>
        {step === 0 && <>{textField("title","Research title")}{textField("description","Research description")}</>}
        {step === 1 && <>{textField("objectives","Research objectives")}{textField("purpose","Intended data usage")}{textField("outcomes","Expected outcomes")}</>}
        {step === 2 && <ScopeInputs options={categories} selected={proposal.categories} change={value => patch("categories",value)} />}
        {step === 3 && <>{age("minAge","Minimum age")}{age("maxAge","Maximum age")}
          <label>Broad region<select value={proposal.criteria.region ?? ""} onChange={event =>
            patch("criteria",{...proposal.criteria,region:event.target.value || null})}>
            <option value="">All fixture regions</option>{regions.map(region => <option key={region} value={region}>{label(region)}</option>)}
          </select></label><p>The cohort uses explicitly identified adult synthetic fixtures.</p></>}
        {step === 4 && <>{textField("privacy","Privacy and ethical considerations")}
          <label>Study duration (days)<input type="number" min={1} max={180} value={proposal.durationDays}
            onChange={event => patch("durationDays",Number(event.target.value))} /></label>
          <label>Dataset retention (days)<input type="number" min={1} max={90} value={proposal.retentionDays}
            onChange={event => patch("retentionDays",Number(event.target.value))} /></label>
          <label className="research-checkbox"><input type="checkbox" checked={proposal.exportRequested}
            onChange={event => patch("exportRequested",event.target.checked)} />Request aggregate CSV export</label></>}
      </form>
      {step === 5 && <><h3>{proposal.title}</h3><ProposalFacts proposal={proposal} /></>}
      {validation && <ErrorState message={validation} />}{save.isError && <ErrorState message={message(save.error)} />}
      <div className="research-actions">
        {step > 0 && <Button disabled={save.isPending} onClick={() => { setStep(step - 1); setValidation(""); }}>Previous</Button>}
        {step < 5 && <Button variant="primary" onClick={next}>Next</Button>}
        {step === 5 && <>
          <Button disabled={save.isPending} onClick={() => {
            if (current && ["APPROVED","ACTIVE"].includes(current.project.status)) setConfirm(true);
            else save.mutate(false);
          }}>Save draft</Button>
          <Button variant="primary" disabled={save.isPending} onClick={() => setConfirm(true)}>Review submission</Button>
        </>}
      </div>
    </section>
    {confirm && <ConfirmationDialog title="Confirm proposal revision"
      description={current && ["APPROVED","ACTIVE"].includes(current.project.status) ?
        "Saving a new version ends the previous scope and invalidates its datasets. The new version needs review and fresh consent." :
        "Submit the current purpose, cohort, and scope for an educational administrator review."}
      action={current && ["APPROVED","ACTIVE"].includes(current.project.status) ? "Save new draft" : "Submit proposal"}
      onClose={() => setConfirm(false)} onConfirm={() => {
        setConfirm(false);
        save.mutate(!(current && ["APPROVED","ACTIVE"].includes(current.project.status)));
      }} />}
  </div>;
}
