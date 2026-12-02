import axios from "axios";

export const api = axios.create({ baseURL: "/api/v1", withCredentials: true });
let access = "";
let renewing: Promise<void> | undefined;
export function useToken(token: string) {
  access = token;
}

api.interceptors.request.use(async (config) => {
  if (access) config.headers.Authorization = "Bearer " + access;
  if (!["get", "head", "options"].includes(config.method ?? "get")) {
    const { data } = await axios.get("/api/v1/auth/csrf");
    config.headers["X-XSRF-TOKEN"] = data.token;
  }
  return config;
});
export function renew() {
  return (renewing ??= api
    .post("/auth/refresh")
    .then((r) => useToken(r.data.accessToken))
    .finally(() => {
      renewing = undefined;
    }));
}
api.interceptors.response.use(
  (r) => r,
  async (error) => {
    const config = error.config;
    if (
      config &&
      !config.retried &&
      error.response?.status === 401 &&
      !config.url.startsWith("/auth/")
    ) {
      config.retried = true;
      useToken("");
      await renew();
      return api.request(config);
    }
    throw error;
  },
);
export function message(error: unknown) {
  return axios.isAxiosError(error)
    ? error.response?.data?.detail ||
        (error.response?.status === 401
          ? "Please sign in with valid credentials."
          : "The request could not be completed.")
    : "The request could not be completed.";
}
