// @vitest-environment jsdom
// Grok Bot sign-in on /login (CONTRACT.md §21): "Đăng nhập bằng email" opens an email + password form.
import { fireEvent, screen } from "@testing-library/react";
import { fakeFetch, json, renderAt } from "./helpers";

afterEach(() => {
  vi.unstubAllGlobals();
});

const ROUTES = {
  // No Google config in the tests: the Google button shows an error, the email link still works.
  "GET /api/web/auth/config": json(500, { code: "INTERNAL", message: "x" }),
};

function openForm() {
  renderAt("/login");
  fireEvent.click(screen.getByTestId("bot-login-toggle"));
}

function fill(email: string, password: string) {
  fireEvent.change(screen.getByTestId("bot-email"), { target: { value: email } });
  fireEvent.change(screen.getByTestId("bot-password"), { target: { value: password } });
  fireEvent.click(screen.getByTestId("bot-login"));
}

describe("email login", () => {
  it("the link shows the form with labels and autocomplete names", () => {
    fakeFetch(ROUTES);
    renderAt("/login");
    expect(screen.queryByTestId("bot-email")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Đăng nhập bằng email" }));
    const email = screen.getByLabelText("Email");
    const password = screen.getByLabelText("Mật khẩu");
    expect(email.getAttribute("type")).toBe("email");
    expect(email.getAttribute("autocomplete")).toBe("username");
    expect(password.getAttribute("type")).toBe("password");
    expect(password.getAttribute("autocomplete")).toBe("current-password");
    expect(screen.getByRole("button", { name: "Đăng nhập" })).toBeTruthy();
  });

  it("401 shows 'Sai email hoặc mật khẩu' and stays on /login", async () => {
    const fake = fakeFetch({ ...ROUTES, "POST /api/web/auth/password": json(401, { code: "UNAUTHORIZED", message: "no" }) });
    openForm();
    fill(" bot@example.com ", "wrong");
    expect(await screen.findByText("Sai email hoặc mật khẩu")).toBeTruthy();
    const [write] = fake.writes();
    expect(write?.body).toEqual({ email: "bot@example.com", password: "wrong" });
    expect(write?.headers.get("X-HB")).toBe("1");
    expect(screen.getByTestId("bot-email")).toBeTruthy();
    expect((screen.getByTestId("bot-password") as HTMLInputElement).value).toBe("");
  });

  it("429 shows the lock message", async () => {
    fakeFetch({ ...ROUTES, "POST /api/web/auth/password": json(429, { code: "RATE_LIMITED", message: "locked" }) });
    openForm();
    fill("bot@example.com", "pw");
    expect(await screen.findByText("Thử sai nhiều lần, chờ 15 phút")).toBeTruthy();
  });

  it("404 (bot is off) shows the shared error text", async () => {
    fakeFetch({ ...ROUTES, "POST /api/web/auth/password": json(404, { code: "NOT_FOUND", message: "off" }) });
    openForm();
    fill("bot@example.com", "pw");
    expect(await screen.findByText("Không tìm thấy dữ liệu này.")).toBeTruthy();
  });

  it("success as the bot goes to Duyệt bài", async () => {
    fakeFetch({
      ...ROUTES,
      "POST /api/web/auth/password": json(200, { email: "bot@example.com", role: "bot" }),
      "GET /api/web/auth/me": json(200, { email: "bot@example.com", role: "bot" }),
      "GET /api/web/lessons": json(200, { lessons: [] }),
    });
    openForm();
    fill("bot@example.com", "right");
    expect(await screen.findByText("Không có bài nào cần duyệt.")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Duyệt bài" })).toBeTruthy();
  });
});
