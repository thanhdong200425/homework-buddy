// Mock mode: fake data in the browser, for `npm run dev` without a working Worker.
// Only in dev builds. In a production build `import.meta.env.DEV` is false, so Vite removes
// the mock code from the bundle.

let mockOn = false;

export function isMockMode(): boolean {
  // `import.meta.env.DEV &&` lets the production build remove every mock-only branch.
  return import.meta.env.DEV && mockOn;
}

export function setMockMode(on: boolean): void {
  mockOn = on;
}

/**
 * True when the dev build should use fake data: VITE_MOCK_API=1, or "?mock=1" in the address.
 * "?mock=1" is remembered for the tab (sessionStorage), so it still works after a reload of another page.
 * "?mock=0" turns it off again.
 */
export function wantsMock(): boolean {
  if (!import.meta.env.DEV) return false;
  if (import.meta.env.VITE_MOCK_API === "1") return true;
  const param = new URLSearchParams(window.location.search).get("mock");
  try {
    if (param === "1") window.sessionStorage.setItem("hb_mock", "1");
    if (param === "0") window.sessionStorage.removeItem("hb_mock");
    return window.sessionStorage.getItem("hb_mock") === "1";
  } catch {
    return param === "1";
  }
}
