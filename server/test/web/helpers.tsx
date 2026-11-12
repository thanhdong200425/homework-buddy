// Helpers for the web tests: a fake fetch with recorded calls, and rendering the app at a path.
// No real network: every request goes to the routes given to fakeFetch().

import { render } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { AppRoutes } from "../../src/web/App";

export interface RecordedCall {
  method: string;
  path: string;
  headers: Headers;
  credentials: RequestCredentials | undefined;
  body: unknown;
}

type Handler = (call: RecordedCall) => Response | Promise<Response>;

export function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

/**
 * Replaces globalThis.fetch. Keys are "METHOD /path" (the path without the query) or
 * "METHOD /path?query" for an exact match. A handler can be a list: one answer per call, the last repeats.
 */
export function fakeFetch(routes: Record<string, Handler | Response | Handler[]>) {
  const calls: RecordedCall[] = [];
  const counters = new Map<string, number>();
  const fetchFn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(typeof input === "string" ? input : input instanceof URL ? input.href : input.url, "http://localhost:8787");
    const method = (init?.method ?? "GET").toUpperCase();
    let body: unknown = undefined;
    if (typeof init?.body === "string") body = JSON.parse(init.body);
    const call: RecordedCall = {
      method,
      path: `${url.pathname}${url.search}`,
      headers: new Headers(init?.headers),
      credentials: init?.credentials,
      body,
    };
    calls.push(call);
    const key = [`${method} ${url.pathname}${url.search}`, `${method} ${url.pathname}`].find((k) => k in routes);
    if (key === undefined) return json(404, { code: "NOT_FOUND", message: `No fake for ${method} ${url.pathname}` });
    const route = routes[key];
    if (route instanceof Response) return route.clone();
    if (Array.isArray(route)) {
      const index = counters.get(key) ?? 0;
      counters.set(key, index + 1);
      const handler = route[Math.min(index, route.length - 1)];
      if (!handler) throw new Error("empty handler list");
      return handler(call);
    }
    if (route === undefined) throw new Error("missing route");
    return route(call);
  });
  vi.stubGlobal("fetch", fetchFn);
  return { calls, fetchFn, writes: () => calls.filter((call) => call.method !== "GET") };
}

export function renderAt(path: string) {
  // jsdom has no real scrollTo; the layout calls it on each page change.
  window.scrollTo = vi.fn() as unknown as typeof window.scrollTo;
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  );
}

export const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A valid DecisionAnswer for a help decision. */
export function helpAnswer(helpId: string, decisionId: string) {
  return {
    applied: true,
    change: {
      seq: 7,
      decisionId,
      change: { kind: "HELP_RESOLVED", helpId, questionId: "q1", note: "", resolvedAt: 1_700_000_000_000, questionPatch: null },
    },
    message: null,
  };
}
