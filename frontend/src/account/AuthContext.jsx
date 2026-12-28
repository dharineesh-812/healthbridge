import { createContext, useCallback, useContext, useEffect, useMemo, useRef } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { isAxiosError } from "axios";
import { api, isWorkspaceProvisioningError, readSession, useToken } from "./client";

/**
 * @typedef {Record<string, string | number | boolean | null | undefined>} Profile
 * @typedef {{
 *   id: string;
 *   email: string;
 *   role: string;
 *   status: string;
 *   profile: Profile;
 *   onboardingRequired?: boolean;
 * }} User
 * @typedef {"loading" | "authenticated" | "unauthenticated" | "error"} AuthStatus
 * @typedef {{
 *   status: AuthStatus;
 *   user: User | null;
 *   error: unknown;
 *   refresh: () => Promise<User | null>;
 *   setUser: (user: User | null) => void;
 *   logout: () => Promise<void>;
 *   isSigningOut: () => boolean;
 * }} AuthContextValue
 */

const AuthContext = createContext(null);

/**
 * Returns the authenticated dashboard route for a given user role.
 * @param {string | undefined} role
 * @returns {string}
 */
export function dashboardRoute(role) {
  switch (role) {
    case "PATIENT":
    case "DOCTOR":
    case "RESEARCHER":
    case "ADMIN":
      return "/dashboard";
    default:
      return "/dashboard";
  }
}

/**
 * Formats an account role identifier for display.
 * @param {string | undefined} role
 * @returns {string}
 */
export function roleLabel(role) {
  if (!role) return "User";
  if (role === "ADMIN") return "Administrator";
  return role.charAt(0) + role.slice(1).toLowerCase();
}

/**
 * Resolves a user's display name from profile full_name with email fallback.
 * @param {User} user
 * @returns {string}
 */
export function userDisplayName(user) {
  const fullName = String(user?.profile?.full_name ?? "").trim();
  return fullName || user?.email || "";
}

/**
 * Validates that a session payload matches the expected authenticated user shape.
 * @param {unknown} value
 * @returns {User}
 */
function normalizeSessionUser(value) {
  if (!value || typeof value !== "object") {
    throw new Error("Malformed session response.");
  }
  const candidate = value;
  if (typeof candidate.id !== "string" || typeof candidate.email !== "string" || typeof candidate.role !== "string") {
    throw new Error("Malformed session user payload.");
  }
  return {
    ...candidate,
    profile: candidate.profile && typeof candidate.profile === "object" ? candidate.profile : {},
  };
}

/**
 * Provides server-backed authentication state to public and protected routes.
 * @param {{ children: import("react").ReactNode }} props
 */
export function AuthProvider({ children }) {
  const queryClient = useQueryClient();
  const signingOut = useRef(false);

  const session = useQuery({
    queryKey: ["session"],
    staleTime: 60_000,
    retry: (attempt, error) => isWorkspaceProvisioningError(error) && attempt < 5,
    retryDelay: 1500,
    queryFn: async () => {
      try {
        const current = await readSession();
        return normalizeSessionUser(current);
      } catch (error) {
        if (isAxiosError(error) && error.response?.status === 401) return null;
        throw error;
      }
    },
  });

  useEffect(() => {
    function handleExpired() {
      useToken("");
      void queryClient.cancelQueries();
      queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== "session" });
      queryClient.setQueryData(["session"], null);
    }
    window.addEventListener("healthbridge:session-expired", handleExpired);
    return () => window.removeEventListener("healthbridge:session-expired", handleExpired);
  }, [queryClient]);

  const setUser = useCallback((next) => {
    if (next) signingOut.current = false;
    queryClient.setQueryData(["session"], next ? normalizeSessionUser(next) : null);
  }, [queryClient]);

  const refresh = useCallback(async () => {
    const result = await session.refetch();
    return result.data ?? null;
  }, [session]);

  const logout = useCallback(async () => {
    signingOut.current = true;
    try {
      await api.post("/auth/logout");
      useToken("");
      await queryClient.cancelQueries();
      queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== "session" });
      queryClient.setQueryData(["session"], null);
    } catch (error) {
      signingOut.current = false;
      throw error;
    }
  }, [queryClient]);

  const isSigningOut = useCallback(() => signingOut.current, []);

  const value = useMemo(() => {
    let status = "loading";
    if (session.data) status = "authenticated";
    else if (session.isError) status = "error";
    else if (!session.isPending && session.data === null) status = "unauthenticated";

    return {
      status,
      user: session.data ?? null,
      error: session.error ?? null,
      refresh,
      setUser,
      logout,
      isSigningOut,
    };
  }, [session.data, session.isError, session.isPending, session.error, refresh, setUser, logout, isSigningOut]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

/**
 * Reads the shared authentication context. Must be called inside AuthProvider.
 * @returns {AuthContextValue}
 */
export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used inside AuthProvider");
  return context;
}
