// OWNER: server-ai. Vite's "?raw" import gives the file content as a string.
// Why "?raw" and not a plain "*.md" import: the Cloudflare Vite plugin only treats .txt, .html and
// .sql files as text modules, so a plain .md import breaks `vite build` and Vitest.
declare module "*.md?raw" {
  const text: string;
  export default text;
}
