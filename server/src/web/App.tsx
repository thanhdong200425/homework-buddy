// OWNER: web. Routes and the page frame of the dashboard.
// - Mobile first: on a phone the main menu is a bar at the bottom (easy to reach with the thumb).
//   On a wide screen the same menu sits in the top bar.
// - A 401 from any API call sends the user to /login (and back to this page after login).
// - Grok Bot (role "bot", CONTRACT.md §21): the menu has only "Duyệt bài", and every other page goes
//   to /lessons. The page shows at once (no wait for /me, so the owner gets no extra delay). When /me
//   says "bot", an owner page is replaced by /lessons. The menu stays empty until /me answers.
//   When /me fails (not 401), the layout acts as the owner: an older server has no role.
//   After the email login, LoginPage already sends the bot to /lessons.

import { lazy, Suspense, useEffect, useRef } from "react";
import { BrowserRouter, Link, Navigate, NavLink, Outlet, Route, Routes, useLocation, useNavigate } from "react-router";
import type { WebRole } from "../shared/web-api";
import { api, roleOf, setUnauthorizedHandler } from "./api";
import { botMayOpen } from "./botRoutes";
import { useLoad } from "./hooks";
import { isMockMode } from "./mode";
import { Empty, Loading, PageTitle } from "./ui";
import { HelpDetailPage } from "./pages/HelpDetailPage";
import { HelpListPage } from "./pages/HelpListPage";
import { KidPage } from "./pages/KidPage";
import { LessonDetailPage } from "./pages/LessonDetailPage";
import { LessonsPage } from "./pages/LessonsPage";
import { LoginPage } from "./pages/LoginPage";
import { OverviewPage } from "./pages/OverviewPage";
import { CheckSessionPage, ReviewSessionPage } from "./pages/SessionPages";

// Settings has charts (big library): load it only when it opens.
const SettingsPage = lazy(() => import("./pages/SettingsPage").then((module) => ({ default: module.SettingsPage })));

export function App() {
  return (
    <BrowserRouter>
      <AppRoutes />
    </BrowserRouter>
  );
}

/** The routes without a router, so tests can use a MemoryRouter. */
export function AppRoutes() {
  return (
    <>
      <UnauthorizedRedirect />
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route element={<Layout />}>
          <Route index element={<OverviewPage />} />
          <Route path="kids/:id" element={<KidPage />} />
          <Route path="check-sessions/:id" element={<CheckSessionPage />} />
          <Route path="review-sessions/:id" element={<ReviewSessionPage />} />
          <Route path="lessons" element={<LessonsPage />} />
          <Route path="lessons/:id" element={<LessonDetailPage />} />
          <Route path="help" element={<HelpListPage />} />
          <Route path="help/:id" element={<HelpDetailPage />} />
          <Route
            path="settings"
            element={
              <Suspense fallback={<Loading />}>
                <SettingsPage />
              </Suspense>
            }
          />
          <Route path="*" element={<NotFoundPage />} />
        </Route>
      </Routes>
    </>
  );
}

function UnauthorizedRedirect() {
  const navigate = useNavigate();
  const location = useLocation();
  const here = useRef(location);
  here.current = location;
  useEffect(
    () =>
      setUnauthorizedHandler(() => {
        const current = here.current;
        if (current.pathname === "/login") return;
        void navigate("/login", { replace: true, state: { from: `${current.pathname}${current.search}` } });
      }),
    [navigate],
  );
  return null;
}

const NAV = [
  { to: "/", label: "Tổng quan", icon: "home", end: true },
  { to: "/lessons", label: "Duyệt bài", icon: "book", end: false },
  { to: "/help", label: "Cần anh/chị", icon: "hand", end: false },
  { to: "/settings", label: "Cài đặt", icon: "gear", end: false },
] as const;

function Layout() {
  const location = useLocation();
  // Loaded once: the layout stays mounted while the user moves between pages.
  const [me] = useLoad(() => api.me(), []);
  const role: WebRole | null = me.status === "loading" ? null : me.status === "ready" ? roleOf(me.data) : "owner";
  const nav = role === null ? [] : role === "bot" ? NAV.filter((item) => item.to === "/lessons") : NAV;
  const redirect = role === "bot" && !botMayOpen(location.pathname);
  // Scroll to the top on a new page (not on a tab change inside the same page).
  useEffect(() => {
    window.scrollTo?.(0, 0);
  }, [location.pathname]);

  return (
    <div className="app">
      <a href="#main" className="skip-link">
        Tới nội dung chính
      </a>
      <header className="topbar">
        <Link to={role === "bot" ? "/lessons" : "/"} className="brand">
          <span aria-hidden="true">📚</span> Homework Buddy
        </Link>
        {import.meta.env.DEV && isMockMode() && <span className="mock-badge">Dữ liệu giả</span>}
        <nav className="main-nav" aria-label="Menu chính">
          {nav.map((item) => (
            <NavLink key={item.to} to={item.to} end={item.end} className={({ isActive }) => (isActive ? "nav-item nav-active" : "nav-item")}>
              <NavIcon name={item.icon} />
              <span>{item.label}</span>
            </NavLink>
          ))}
        </nav>
      </header>
      <main id="main" className="main">
        {redirect ? <Navigate to="/lessons" replace /> : <Outlet />}
      </main>
    </div>
  );
}

function NavIcon({ name }: { name: (typeof NAV)[number]["icon"] }) {
  const common = {
    width: 24,
    height: 24,
    viewBox: "0 0 24 24",
    fill: "none",
    stroke: "currentColor",
    strokeWidth: 2,
    strokeLinecap: "round" as const,
    strokeLinejoin: "round" as const,
    "aria-hidden": true,
    className: "nav-icon",
  };
  switch (name) {
    case "home":
      return (
        <svg {...common}>
          <path d="M3 10.5 12 3l9 7.5" />
          <path d="M5 9.5V21h14V9.5" />
        </svg>
      );
    case "book":
      return (
        <svg {...common}>
          <path d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2z" />
          <path d="M4 19V5" />
          <path d="m9 10 2 2 4-4" />
        </svg>
      );
    case "hand":
      return (
        <svg {...common}>
          <circle cx="12" cy="12" r="9" />
          <path d="M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.6.3-1 .9-1 1.6V14" />
          <path d="M12 17.5h.01" />
        </svg>
      );
    case "gear":
      return (
        <svg {...common}>
          <circle cx="12" cy="12" r="3" />
          <path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z" />
        </svg>
      );
  }
}

function NotFoundPage() {
  return (
    <>
      <PageTitle title="Không tìm thấy trang" back={{ to: "/", label: "Tổng quan" }} />
      <Empty>Trang này không có. Anh/chị quay về Tổng quan nhé.</Empty>
    </>
  );
}
