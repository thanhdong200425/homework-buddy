CREATE TABLE "bot_actions" (
	"id" text PRIMARY KEY NOT NULL,
	"kind" text NOT NULL,
	"lesson_id" text NOT NULL,
	"target_id" text NOT NULL,
	"decision_id" text NOT NULL,
	"edited_count" integer DEFAULT 0 NOT NULL,
	"changes" jsonb,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "review_flags" (
	"id" text PRIMARY KEY NOT NULL,
	"target_kind" text NOT NULL,
	"target_id" text NOT NULL,
	"lesson_id" text NOT NULL,
	"category" text NOT NULL,
	"note" text NOT NULL,
	"created_by" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"resolved_at" timestamp with time zone,
	"resolved_by" text
);
--> statement-breakpoint
ALTER TABLE "web_sessions" ADD COLUMN "role" text DEFAULT 'owner' NOT NULL;--> statement-breakpoint
CREATE INDEX "bot_actions_lesson_idx" ON "bot_actions" USING btree ("lesson_id");--> statement-breakpoint
CREATE UNIQUE INDEX "bot_actions_decision_idx" ON "bot_actions" USING btree ("decision_id");--> statement-breakpoint
CREATE UNIQUE INDEX "review_flags_open_idx" ON "review_flags" USING btree ("target_kind","target_id") WHERE resolved_at IS NULL;--> statement-breakpoint
CREATE INDEX "review_flags_lesson_idx" ON "review_flags" USING btree ("lesson_id");