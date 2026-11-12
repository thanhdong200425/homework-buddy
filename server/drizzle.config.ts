import { defineConfig } from "drizzle-kit";

// Migrations run from your machine against Neon (direct connection string, not Hyperdrive):
//   DATABASE_URL=postgres://... npm run db:migrate
export default defineConfig({
  dialect: "postgresql",
  schema: "./src/worker/db/schema.ts",
  out: "./drizzle",
  dbCredentials: { url: process.env.DATABASE_URL ?? "" },
});
