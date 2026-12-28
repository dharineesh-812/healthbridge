import axios from "axios";

export const api = axios.create({ baseURL: "/api/v1", withCredentials: true });
export const splitIdentity = import.meta.env.VITE_HEALTHBRIDGE_TWO_SERVICE === "1";

class WorkspaceProvisioningError extends Error {}

export const isWorkspaceProvisioningError = (error) => error instanceof WorkspaceProvisioningError;

let access = "";
let expiresAt = 0;
let renewing;

/**
 * Updates the in-memory access token and decodes its expiry claim for proactive refresh.
 * The resource server remains responsible for token validation.
 * @param {string} token
 */
export function useToken(token) {
  access = typeof token === "string" ? token : "";
  expiresAt = 0;
  if (access) {
    try {
      const encoded = access.split(".")[1];
      if (encoded) {
        const payload = JSON.parse(atob(encoded.replace(/-/g, "+").replace(/_/g, "/")));
        if (typeof payload?.exp === "number") expiresAt = payload.exp * 1000;
      }
    } catch { /* The resource server remains responsible for token validation. */ }
  }
}

api.interceptors.request.use(async (config) => {
  const cookieAuth = /^\/auth\/(login|refresh|logout|password|register\/[^/]+)$/.test(config.url ?? "");
  if (splitIdentity && access && expiresAt && expiresAt - Date.now() < 45_000 && !cookieAuth) await renew();
  if (access && !cookieAuth) config.headers.Authorization = "Bearer " + access;
  else config.headers.delete("Authorization");
  if (!["get", "head", "options"].includes(config.method ?? "get")) {
    const { data } = await axios.get("/api/v1/auth/csrf");
    if (data?.token) config.headers["X-XSRF-TOKEN"] = data.token;
  }
  return config;
});

/**
 * Refreshes the access token using the server-side session cookie.
 * Deduplicates concurrent refresh calls.
 * @returns {Promise<void>}
 */
export function renew() {
  return (renewing ??= api
    .post("/auth/refresh")
    .then((r) => useToken(r.data?.accessToken))
    .finally(() => {
      renewing = undefined;
    }));
}

/**
 * Loads the currently authenticated user profile from the Core Service.
 * Attempts a token renewal when no valid in-memory access token is available.
 * @returns {Promise<unknown>}
 */
export async function readSession() {
  if (access) {
    try {
      return (await api.get("/auth/me")).data;
    } catch (error) {
      if (!axios.isAxiosError(error) || error.response?.status !== 401) throw error;
    }
  }
  await renew();
  try {
    return (await api.get("/auth/me")).data;
  } catch (error) {
    if (splitIdentity && axios.isAxiosError(error) && error.response?.status === 401) {
      const identity = (await api.get("/auth/identity")).data;
      if (identity?.status === "ACTIVE") throw new WorkspaceProvisioningError();
    }
    throw error;
  }
}

api.interceptors.response.use(
  (r) => r,
  async (error) => {
    const config = error?.config;
    if (
      config &&
      !config.retried &&
      error.response?.status === 401 &&
      typeof config.url === "string" &&
      !config.url.startsWith("/auth/")
    ) {
      config.retried = true;
      try {
        if (!access || config.headers?.Authorization === "Bearer " + access) await renew();
      } catch (renewalError) {
        if (axios.isAxiosError(renewalError) && renewalError.response?.status === 401)
          window.dispatchEvent(new Event("healthbridge:session-expired"));
        throw renewalError;
      }
      return api.request(config);
    }
    throw error;
  },
);

/**
 * Converts an API or unexpected error into a safe user-facing message.
 * @param {unknown} error
 * @returns {string}
 */
export function message(error) {
  if (error instanceof WorkspaceProvisioningError) return "Your healthcare workspace is being provisioned. Try again shortly.";
  if (!axios.isAxiosError(error)) return "The request could not be completed.";
  const status = error.response?.status;
  const detail = error.response?.data?.detail;
  if (status && status < 500 && typeof detail === "string" && detail) return detail;
  if (status === 503 && detail === "Medical document storage is temporarily unavailable.") return detail;
  if (status === 401) return "Please sign in with valid credentials.";
  if (status === 503 || !error.response) return "The service is temporarily unavailable. Please try again.";
  return "The request could not be completed.";
}
