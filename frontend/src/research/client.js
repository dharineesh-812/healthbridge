import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

export const labels = {
  AGE_GROUP: "Age group",
  REGION: "Broad region",
  RECORD_CATEGORY: "Latest record category",
  CONSULTATION_QUARTER: "Latest consultation quarter",
};
export const categories = Object.keys(labels);
export const regions = ["NORTH", "SOUTH", "EAST", "WEST", "CENTRAL"];
export const label = (value) => String(value ?? "").toLowerCase().replaceAll("_", " ").replace(/^./, c => c.toUpperCase());
export const date = (value) => value ? new Date(value).toLocaleString() : "—";
export const root = "/research";
export const adminRoot = "/admin/research";

/**
 * Fetches research API data with optional conditional execution and polling.
 * @param {string} path
 * @param {object} [params]
 * @param {{ enabled?: boolean; refresh?: number }} [options]
 */
export function useResearch(path, params, options) {
  return useQuery({
    queryKey: ["research", path, params],
    queryFn: async ({ signal }) => (await api.get(path, { params, signal })).data,
    retry: false,
    enabled: options?.enabled,
    refetchInterval: options?.refresh,
  });
}

/**
 * Runs a research mutation and invalidates research and notification caches on success.
 * @param {(value: any) => Promise<any>} run
 * @param {(value: any) => void} [done]
 */
export function useResearchAction(run, done) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: run,
    onSuccess: value => {
      void client.invalidateQueries({ queryKey: ["research"] });
      void client.invalidateQueries({ queryKey: ["appointment"] });
      done?.(value);
    },
  });
}

export const post = async (path, data) => (await api.post(path, data)).data;
