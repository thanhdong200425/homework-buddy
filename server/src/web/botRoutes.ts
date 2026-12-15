// The pages a Grok Bot session may open (CONTRACT.md §21). The Worker has its own allow list for the
// API; this one only keeps the bot away from owner pages in the browser.

/** True for the lesson list and one lesson. */
export function botMayOpen(pathname: string): boolean {
  return pathname === "/lessons" || /^\/lessons\/[^/]+\/?$/.test(pathname);
}
