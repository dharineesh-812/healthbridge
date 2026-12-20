import { lazy, Suspense } from "react";
import { useLocation } from "react-router";
import { Portal, type User } from "./Portal";
import { LoadingState, PageHeader } from "../ui/primitives";
import "../medical/medical.css";
import "../insurance/insurance.css";

const Management = lazy(() => import("../discovery/Management").then(module => ({ default: module.DiscoveryTools })));
const Appointments = lazy(() => import("../appointment/AppointmentPages").then(module => ({ default: module.Appointments })));
const AppointmentPage = lazy(() => import("../appointment/AppointmentPages").then(module => ({ default: module.AppointmentPage })));
const Policies = lazy(() => import("../insurance/MyInsurance").then(module => ({ default: module.MyInsurance })));
const InsuranceHistory = lazy(() => import("../insurance/MyInsurance").then(module => ({ default: module.InsuranceHistory })));
const AdminInsurance = lazy(() => import("../insurance/AdminInsurance").then(module => ({ default: module.AdminInsurance })));
const Records = lazy(() => import("../medical/PatientRecords").then(module => ({ default: module.PatientRecords })));
const RecordDetail = lazy(() => import("../medical/PatientRecords").then(module => ({ default: module.MedicalRecordDetail })));
const Access = lazy(() => import("../medical/Access").then(module => ({ default: module.RecordAccess })));
const DoctorWorkspace = lazy(() => import("../medical/DoctorRecords").then(module => ({ default: module.DoctorWorkspace })));
const SharedRecords = lazy(() => import("../medical/DoctorRecords").then(module => ({ default: module.SharedRecords })));
const AdminRecords = lazy(() => import("../medical/AdminMedical").then(module => ({ default: module.AdminMedicalRecords })));
const SystemOperations = lazy(() => import("../operations/SystemOperations").then(module => ({ default: module.SystemOperations })));
const ResearchProjects = lazy(() => import("../research/ResearchWorkspace").then(module => ({ default: module.ResearchProjects })));
const ResearchProject = lazy(() => import("../research/ResearchWorkspace").then(module => ({ default: module.ResearchProjectPage })));
const ResearchAnalytics = lazy(() => import("../research/ResearchWorkspace").then(module => ({ default: module.ResearchAnalytics })));
const ResearchParticipation = lazy(() => import("../research/Participation").then(module => ({ default: module.ResearchParticipation })));
const ProposalBuilder = lazy(() => import("../research/ProposalBuilder").then(module => ({ default: module.ProposalBuilder })));

function workspacePage(user: User, path: string) {
  const patient = user.role === "PATIENT", admin = user.role === "ADMIN";
  if (admin && path === "/admin/system") return <SystemOperations />;
  const doctor = user.role === "DOCTOR" && user.profile.verification_status === "APPROVED";
  const researcher = user.role === "RESEARCHER" && user.profile.verification_status === "APPROVED";
  if (admin && path === "/admin/research") return <ResearchProjects admin />;
  if (researcher && path === "/research/projects") return <ResearchProjects />;
  if (researcher && path === "/research/projects/new") return <ProposalBuilder />;
  if (researcher && path === "/research/datasets") return <ResearchProjects mode="datasets" />;
  if (researcher && path === "/research/analytics") return <ResearchProjects mode="analytics" />;
  if (researcher && path === "/research/cohorts") return <ResearchProjects mode="cohorts" />;
  const project = /^\/(admin\/)?research\/projects\/([\da-f-]{36})(\/edit)?$/i.exec(path);
  if (project && (project[1] ? admin && !project[3] : researcher))
    return <ResearchProject id={project[2]} admin={!!project[1]} edit={!!project[3]} />;
  const dataset = /^\/research\/datasets\/([\da-f-]{36})$/i.exec(path)?.[1];
  if (researcher && dataset) return <ResearchAnalytics id={dataset} />;
  const invitation = /^\/research\/participation\/([\da-f-]{36})$/i.exec(path)?.[1];
  if (patient && (path === "/research/participation" || invitation)) return <ResearchParticipation requestId={invitation} />;
  if (patient && path === "/insurance") return <Policies />;
  if (patient && path === "/insurance/history") return <InsuranceHistory />;
  if (admin && path === "/admin/insurance") return <AdminInsurance />;
  if (admin && path === "/admin/medical-records") return <AdminRecords />;
  if ((admin && path === "/admin/providers") || (doctor && path === "/doctor/schedule")) return <>
    <PageHeader title={admin ? "Provider directory management" : "Schedule and affiliations"} />
    <Management user={user} />
  </>;
  if (patient && path === "/medical-records") return <Records />;
  if (patient && path === "/medical-records/history") return <Records timeline />;
  if (patient && path === "/medical-records/access") return <Access />;
  if (doctor && path === "/medical-records/shared") return <SharedRecords />;
  const record = /^\/medical-records\/([\da-f-]{36})$/i.exec(path)?.[1];
  if (record && (patient || doctor)) return <RecordDetail id={record} patient={patient} />;
  const clinical = /^\/doctor\/appointments\/([\da-f-]{36})\/records$/i.exec(path)?.[1];
  if (clinical && doctor) return <DoctorWorkspace id={clinical} />;
  if (path === "/notifications" || (path.startsWith("/appointments") && (patient || doctor || admin)) ||
      (patient && (path === "/waitlist" || path.startsWith("/booking/")))) return <AppointmentPage user={user} path={path} />;
  if (/^\/(admin|doctor|medical-records|insurance|appointments|booking|waitlist|research)(\/|$)/.test(path)) return (
    <PageHeader title="This page is unavailable for your account" actions={<a className="button button-outline" href="/dashboard">Back to dashboard</a>} />
  );
  return <PageHeader title="Page not found" actions={<a className="button button-outline" href="/dashboard">Back to dashboard</a>} />;
}

export function WorkspaceRoutes() {
  const { pathname } = useLocation();
  return <Portal path={pathname} extension={user => <Suspense fallback={<LoadingState label="Loading workspace…" />}>
    {user.role === "RESEARCHER" ? <ResearchProjects mode="overview" /> : <Appointments role={user.role} dashboard />}
  </Suspense>} page={(user,path) => <Suspense fallback={<LoadingState label="Loading this page…" />}>{workspacePage(user,path)}</Suspense>} />;
}
