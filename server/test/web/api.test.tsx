// @vitest-environment jsdom
import { screen } from "@testing-library/react";
import { api, ApiError, setUnauthorizedHandler } from "../../src/web/api";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const WINNER = {
  seq: 12,
  decisionId: "6b1f2f7e-8f1a-4a43-9a4e-2f2b9d3c1a10",
  change: { kind: "LESSON_DECIDED", lessonId: "l1", status: "READY", title: "Bài 1", subject: "TOAN", reviewedAt: 1_700_000_000_000, items: [] },
};

describe("api client", () => {
  it("sends X-HB: 1, JSON and same-origin credentials on writes, not on reads", async () => {
    const fake = fakeFetch({
      "GET /api/web/overview": json(200, { kids: [], devices: [] }),
      "POST /api/web/help/h1/correct": json(200, { applied: false, change: null, message: null }),
    });
    await api.overview();
    await api.helpCorrect("h1", crypto.randomUUID());
    const [read, write] = fake.calls;
    expect(read?.headers.get("X-HB")).toBeNull();
    expect(read?.credentials).toBe("same-origin");
    expect(write?.method).toBe("POST");
    expect(write?.headers.get("X-HB")).toBe("1");
    expect(write?.headers.get("Content-Type")).toBe("application/json");
    expect(write?.credentials).toBe("same-origin");
  });

  it("sends X-HB on PATCH, PUT and on the 204 writes (revoke, logout)", async () => {
    const fake = fakeFetch({
      "PATCH /api/web/profiles/p1": json(200, { applied: false, change: null, message: null }),
      "POST /api/web/devices/d1/revoke": new Response(null, { status: 204 }),
      "POST /api/web/auth/logout": new Response(null, { status: 204 }),
    });
    await api.updateProfile("p1", { decisionId: crypto.randomUUID(), nickname: "Bé", grade: 2 });
    await api.revokeDevice("d1");
    await api.logout();
    expect(fake.calls.map((call) => call.headers.get("X-HB"))).toEqual(["1", "1", "1"]);
  });

  it("calls the 401 handler and throws an 'unauthorized' error", async () => {
    fakeFetch({ "GET /api/web/overview": json(401, { code: "UNAUTHENTICATED", message: "no session" }) });
    const onUnauthorized = vi.fn();
    const restore = setUnauthorizedHandler(onUnauthorized);
    try {
      await expect(api.overview()).rejects.toMatchObject({ kind: "unauthorized", status: 401 });
      expect(onUnauthorized).toHaveBeenCalledTimes(1);
    } finally {
      restore();
    }
  });

  it("does not call the 401 handler for the login call itself", async () => {
    fakeFetch({ "POST /api/web/auth/google": json(401, { code: "UNAUTHENTICATED", message: "wrong account" }) });
    const onUnauthorized = vi.fn();
    const restore = setUnauthorizedHandler(onUnauthorized);
    try {
      await expect(api.login("x".repeat(20))).rejects.toMatchObject({ kind: "unauthorized" });
      expect(onUnauthorized).not.toHaveBeenCalled();
    } finally {
      restore();
    }
  });

  it("parses 409 ALREADY_DECIDED with the winner", async () => {
    fakeFetch({ "POST /api/web/lessons/l1/reject": json(409, { code: "ALREADY_DECIDED", message: "x", winner: WINNER }) });
    const error = await api.rejectLesson("l1", crypto.randomUUID()).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).kind).toBe("already_decided");
    expect((error as ApiError).winner?.decisionId).toBe(WINNER.decisionId);
  });

  it("turns a wrong answer shape into 'bad_response' and a fetch failure into 'network'", async () => {
    fakeFetch({ "GET /api/web/overview": json(200, { kids: "nope" }) });
    vi.spyOn(console, "warn").mockImplementation(() => {});
    await expect(api.overview()).rejects.toMatchObject({ kind: "bad_response" });
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => {
        throw new TypeError("Failed to fetch");
      }),
    );
    await expect(api.overview()).rejects.toMatchObject({ kind: "network" });
  });

  it("checks request bodies with zod before sending (approve needs 1 to 30 items)", async () => {
    const fake = fakeFetch({});
    await expect(
      api.approveLesson("l1", { decisionId: crypto.randomUUID(), title: "", subject: "TOAN", items: [] }),
    ).rejects.toMatchObject({ kind: "invalid" });
    expect(fake.calls).toHaveLength(0);
  });

  it("tells an expired photo (404) from other photo errors", async () => {
    fakeFetch({
      "GET /api/web/photos/old": new Response(null, { status: 404 }),
      "GET /api/web/photos/broken": new Response(null, { status: 500 }),
    });
    expect(await api.photoProblem("/api/web/photos/old")).toBe("expired");
    expect(await api.photoProblem("/api/web/photos/broken")).toBe("error");
  });
});

describe("401 in the app", () => {
  it("goes to /login when a page gets 401", async () => {
    fakeFetch({
      "GET /api/web/overview": json(401, { code: "UNAUTHENTICATED", message: "no session" }),
      "GET /api/web/auth/config": json(200, { googleClientId: "test-client" }),
    });
    renderAt("/");
    expect(await screen.findByText("Chỉ một tài khoản Google được phép đăng nhập.")).toBeTruthy();
    expect(screen.getByRole("heading", { level: 1, name: "Homework Buddy" })).toBeTruthy();
  });
});
