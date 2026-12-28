import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

export const root = "/medical-records";

export const label = (text) => String(text ?? "").toLowerCase().replaceAll("_", " ").replace(/^./, first => first.toUpperCase());
export const dateTime = (value) => new Date(value).toLocaleString();
export const fileSize = (value) => value >= 1024 * 1024 ? (value / (1024 * 1024)).toFixed(1) + " MB" :
  Math.max(1, Math.round(value / 1024)) + " KB";
export const scopeLabel = (scope) => scope === "READ" ? "Read record and document metadata" : "Read and download documents";

/**
 * Fetches medical records data with focus revalidation.
 * @param {string} path
 * @param {object} [params]
 * @param {boolean} [enabled]
 */
export function useMedicalQuery(path, params, enabled = true) {
  return useQuery({
    queryKey: ["medical", path, params],
    enabled,
    retry: false,
    refetchOnWindowFocus: true,
    queryFn: async ({ signal }) => (await api.get(path, { params, signal })).data,
  });
}

/**
 * Runs a medical-records mutation and refreshes related caches on success.
 * @param {(input: any) => Promise<any>} action
 * @param {(output: any) => void} [completed]
 */
export function useMedicalAction(action, completed) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: action,
    onSuccess: output => {
      completed?.(output);
      void client.invalidateQueries({ queryKey: ["medical"] });
      void client.invalidateQueries({ queryKey: ["appointment", "unread"] });
    },
  });
}

/**
 * Downloads an authorized medical document as a Blob.
 * @param {string} recordId
 * @param {{ id: string }} document
 */
export async function downloadDocument(recordId, document) {
  return (await api.get(root + "/" + recordId + "/documents/" + document.id + "/download", { responseType: "blob" })).data;
}
