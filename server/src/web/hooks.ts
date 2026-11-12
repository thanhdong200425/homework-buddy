// Small React hooks for loading data and sending decisions. No global state library.

import { useCallback, useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router";
import { ApiError, toApiError } from "./api";

function flashOf(state: unknown): string | null {
  if (typeof state === "object" && state !== null && "flash" in state) {
    const flash = (state as { flash: unknown }).flash;
    if (typeof flash === "string") return flash;
  }
  return null;
}

/**
 * A one-time message passed with navigate(to, { state: { flash } }), for example "Đã duyệt bài."
 * We clear it from the history entry, so a reload does not show it again.
 */
export function useFlash(): [string | null, () => void] {
  const location = useLocation();
  const navigate = useNavigate();
  const [flash, setFlash] = useState<string | null>(() => flashOf(location.state));
  useEffect(() => {
    const next = flashOf(location.state);
    if (next === null) return;
    setFlash(next);
    void navigate(`${location.pathname}${location.search}`, { replace: true, state: null });
  }, [location.state, location.pathname, location.search, navigate]);
  return [flash, () => setFlash(null)];
}

export type Loaded<T> =
  | { status: "loading" }
  | { status: "error"; error: ApiError }
  | { status: "ready"; data: T; reloading: boolean };

/**
 * Loads data when [deps] change. `reload()` loads again and keeps the old data on screen
 * while it waits (no flash of the loading state).
 */
export function useLoad<T>(load: () => Promise<T>, deps: readonly unknown[]): [Loaded<T>, () => void] {
  const [state, setState] = useState<Loaded<T>>({ status: "loading" });
  const [version, setVersion] = useState(0);
  const loadRef = useRef(load);
  loadRef.current = load;
  const depsKey = JSON.stringify(deps);
  const lastDepsKey = useRef(depsKey);

  useEffect(() => {
    let alive = true;
    const depsChanged = lastDepsKey.current !== depsKey;
    lastDepsKey.current = depsKey;
    setState((old) => {
      if (old.status === "ready" && !depsChanged) return { ...old, reloading: true };
      return old.status === "loading" ? old : { status: "loading" };
    });
    loadRef.current().then(
      (data) => {
        if (alive) setState({ status: "ready", data, reloading: false });
      },
      (error: unknown) => {
        if (alive) setState({ status: "error", error: toApiError(error) });
      },
    );
    return () => {
      alive = false;
    };
  }, [depsKey, version]);

  const reload = useCallback(() => setVersion((v) => v + 1), []);
  return [state, reload];
}

export type DecisionOutcome<T> =
  /** The server applied it now. */
  | { kind: "done"; answer: T }
  /** 409, but the winner is a decision this page sent before (its answer was lost). Counts as done. */
  | { kind: "done_before" }
  /** 409: the tablet (or someone else) decided first. */
  | { kind: "already_decided"; error: ApiError }
  | { kind: "failed"; error: ApiError };

/**
 * Sends decisions (approve, Đúng, Sai, PIN, ...), one at a time.
 * - Each user action gets a fresh decisionId (crypto.randomUUID()).
 * - After a network error or a server error, the same action (same key) keeps the same decisionId.
 *   Why: the first request may have been applied and only the answer was lost. The server is
 *   idempotent by decisionId, so the retry gets the same answer and nothing is applied twice.
 * - Another action (other key, for example edited items) gets a new decisionId.
 */
export function useDecision() {
  const kept = useRef<{ key: string; id: string } | null>(null);
  const sent = useRef(new Set<string>());
  const running = useRef(false);
  const [busy, setBusy] = useState(false);

  const run = useCallback(async <T,>(key: string, sendIt: (decisionId: string) => Promise<T>): Promise<DecisionOutcome<T> | null> => {
    // A double tap while a request runs does nothing.
    if (running.current) return null;
    running.current = true;
    setBusy(true);
    const decisionId = kept.current?.key === key ? kept.current.id : crypto.randomUUID();
    kept.current = { key, id: decisionId };
    sent.current.add(decisionId);
    try {
      const answer = await sendIt(decisionId);
      kept.current = null;
      return { kind: "done", answer };
    } catch (thrown) {
      const error = toApiError(thrown);
      // Keep the id only when we do not know if the server applied it.
      if (error.kind !== "network" && error.kind !== "server") kept.current = null;
      if (error.kind === "already_decided") {
        const winnerId = error.winner?.decisionId;
        if (winnerId !== undefined && sent.current.has(winnerId)) return { kind: "done_before" };
        return { kind: "already_decided", error };
      }
      return { kind: "failed", error };
    } finally {
      running.current = false;
      setBusy(false);
    }
  }, []);

  return { run, busy };
}
