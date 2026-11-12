// Prompt files are imported as plain text (see "rules" in wrangler.jsonc).
declare module "*.md" {
  const text: string;
  export default text;
}
