// @vitest-environment jsdom
import { pbkdf2Sync } from "node:crypto";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import { fromBase64, hashPin, isValidPin, pinMatches, pinSetFields, toBase64, PIN_ITERATIONS } from "../../src/web/pin";
import { fakeFetch, json, renderAt, UUID_RE } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("PIN hash (same rules as PinHasher.kt)", () => {
  it("equals Node's pbkdf2Sync(pin, salt, 120000, 32, sha256) for a fixed salt", async () => {
    const salt = new Uint8Array(Array.from({ length: 16 }, (_, i) => (i * 37 + 11) % 256));
    const hash = await hashPin("2468", salt, 120_000);
    const expected = pbkdf2Sync("2468", salt, 120_000, 32, "sha256");
    expect(hash.length).toBe(32);
    expect(toBase64(hash)).toBe(expected.toString("base64"));
  });

  it("makes a new 16-byte salt each time, standard base64, 120000 iterations", async () => {
    const a = await pinSetFields("1234");
    const b = await pinSetFields("1234");
    expect(a.iterations).toBe(PIN_ITERATIONS);
    expect(fromBase64(a.salt).length).toBe(16);
    expect(fromBase64(a.hash).length).toBe(32);
    expect(a.salt).toMatch(/^[A-Za-z0-9+/]+={0,2}$/);
    expect(a.salt).not.toBe(b.salt);
    expect(await pinMatches("1234", a)).toBe(true);
    expect(await pinMatches("1235", a)).toBe(false);
  });

  it("accepts only 4 to 6 ASCII digits", () => {
    expect(isValidPin("1234")).toBe(true);
    expect(isValidPin("123456")).toBe(true);
    expect(isValidPin("123")).toBe(false);
    expect(isValidPin("1234567")).toBe(false);
    expect(isValidPin("12a4")).toBe(false);
    expect(isValidPin("١٢٣٤")).toBe(false); // Arabic-Indic digits
  });
});

describe("PIN form on /settings", () => {
  function settingsRoutes() {
    return {
      "GET /api/web/profiles": json(200, { profiles: [] }),
      "GET /api/web/devices": json(200, { devices: [] }),
      "GET /api/web/ai-usage": json(200, {
        daily: [],
        monthCostMicroUsd: 0,
        limits: { dailyCalls: 300, monthlyUsd: 5 },
        errorsByCode: [],
      }),
      "GET /api/web/app-events": json(200, { events: [] }),
      "GET /api/web/auth/me": json(200, { email: "a@example.com" }),
    };
  }

  it("shows a message when the two PINs differ, and sends nothing", async () => {
    const fake = fakeFetch(settingsRoutes());
    renderAt("/settings");
    fireEvent.change(await screen.findByLabelText("Mã PIN mới"), { target: { value: "2468" } });
    fireEvent.change(screen.getByLabelText("Nhập lại mã PIN"), { target: { value: "2469" } });
    fireEvent.click(screen.getByRole("button", { name: "Lưu mã PIN" }));
    expect(await screen.findByText("Hai lần nhập không giống nhau.")).toBeTruthy();
    expect(fake.writes()).toHaveLength(0);
  });

  it("sends only salt + hash (never the PIN) with X-HB, and the hash matches the PIN", async () => {
    const fake = fakeFetch({
      ...settingsRoutes(),
      "PUT /api/web/pin": (call) => {
        const body = call.body as { decisionId: string; salt: string; hash: string; iterations: number };
        return json(200, {
          applied: true,
          change: { seq: 3, decisionId: body.decisionId, change: { kind: "PIN_SET", salt: body.salt, hash: body.hash, iterations: body.iterations } },
          message: null,
        });
      },
    });
    renderAt("/settings");
    fireEvent.change(await screen.findByLabelText("Mã PIN mới"), { target: { value: "2468" } });
    fireEvent.change(screen.getByLabelText("Nhập lại mã PIN"), { target: { value: "2468" } });
    fireEvent.click(screen.getByRole("button", { name: "Lưu mã PIN" }));
    expect(await screen.findByText(/Đã đổi mã PIN/)).toBeTruthy();

    const [write] = fake.writes();
    expect(write?.path).toBe("/api/web/pin");
    expect(write?.headers.get("X-HB")).toBe("1");
    const body = write?.body as { decisionId: string; salt: string; hash: string; iterations: number };
    expect(Object.keys(body).sort()).toEqual(["decisionId", "hash", "iterations", "salt"]);
    expect(body.decisionId).toMatch(UUID_RE);
    expect(body.iterations).toBe(120_000);
    expect(JSON.stringify(body)).not.toContain("2468");
    const expected = pbkdf2Sync("2468", fromBase64(body.salt), 120_000, 32, "sha256");
    expect(body.hash).toBe(expected.toString("base64"));
    await waitFor(() => expect((screen.getByLabelText("Mã PIN mới") as HTMLInputElement).value).toBe(""));
  });
});
