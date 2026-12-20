
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

export const labels = {
  AGE_GROUP: "Age group",
  REGION: "Broad region",
  RECORD_CATEGORY: "Latest record category",
  CONSULTATION_QUARTER: "Latest consultation quarter",
};
export type Category = keyof typeof labels;
export const categories = Object.keys(labels) as Category[];
export const regions = ["NORTH", "SOUTH", "EAST", "WEST", "CENTRAL"];
export const label = (value: string) => value.toLowerCase().replaceAll("_", " ").replace(/^./, c => c.toUpperCase());
export const date = (value?: string | null) => value ? new Date(value).toLocaleString() : "—";
export const root = "/research";
export const adminRoot = "/admin/research";
export type Page<T> = { items: T[]; page: number; hasNext: boolean };
export type Profile = { name: string; institution: string; domain: string };
export type Proposal = {
  title: string; description: string; objectives: string; purpose: string; outcomes: string; privacy: string;
  categories: Category[]; criteria: { minAge: number | null; maxAge: number | null; region: string | null };
  durationDays: number; retentionDays: number; exportRequested: boolean;
};
export type Review = { decision: string; notes: string; categories: Category[]; exportAllowed: boolean; reviewedAt: string };
export type Revision = { version: number; proposal: Proposal; researcher: Profile; createdAt: string; reviews: Review[] };
export type Project = { id: string; status: string; version: number; title: string; researcher: Profile; start?: string; end?: string };
export type Details = { project: Project; revision: Revision };
export type Participation = {
  id: string; projectId: string; version: number; status: string; title: string; purpose: string; researcher: Profile;
  categories: Category[]; exportAllowed: boolean; retentionDays: number; projectEndsAt: string; expiresAt: string;
  decidedAt?: string; withdrawnAt?: string;
};
export type Audit = { event: string; outcome: string; occurredAt: string; actorId?: string; projectId?: string;
  resourceId?: string; correlationId?: string };
export type Overview = { projectCounts: Record<string,number>; availableDatasets: number; activity: Audit[] };
export type Summary = { eligible: string | null; invited: string | null; participating: string | null };
export type Dataset = {
  id: string; projectId: string; projectVersion: number; datasetVersion: number; status: string; categories: Category[];
  exportAllowed: boolean; generatedAt?: string; expiresAt?: string;
};
export type Job = { dataset: Dataset; status: string; failureCode?: string };
export type Snapshot = { disclosure: string; participantBand: string | null;
  charts: { category: Category; suppressed: boolean; cells: { label: string; countBand: string }[] }[] };

export function useResearch<T>(path: string, params?: object, options?: { enabled?: boolean; refresh?: number }) {
  return useQuery({
    queryKey: ["research", path, params],
    queryFn: async ({ signal }) => (await api.get<T>(path, { params, signal })).data,
    retry: false, enabled: options?.enabled, refetchInterval: options?.refresh,
  });
}
export function useResearchAction<T, R>(run: (value: T) => Promise<R>, done?: (value: R) => void) {
  const client = useQueryClient();
  return useMutation({ mutationFn: run, onSuccess: value => {
    void client.invalidateQueries({ queryKey: ["research"] });
    void client.invalidateQueries({ queryKey: ["appointment"] });
    done?.(value);
  } });
}
export const post = async <T>(path: string, data?: unknown) => (await api.post<T>(path, data)).data;
