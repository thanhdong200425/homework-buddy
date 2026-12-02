CREATE TABLE "review_variants" (
	"id" text PRIMARY KEY NOT NULL,
	"item_id" text NOT NULL,
	"profile_id" text NOT NULL,
	"lesson_id" text NOT NULL,
	"position" integer NOT NULL,
	"question" text NOT NULL,
	"answer" text NOT NULL,
	"hint" text NOT NULL,
	"criteria" text NOT NULL,
	"expression" text DEFAULT '' NOT NULL,
	"status" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"decided_at" timestamp with time zone,
	"decided_by" text
);
--> statement-breakpoint
ALTER TABLE "help_requests" ADD COLUMN "review_variant_id" text;--> statement-breakpoint
ALTER TABLE "review_attempts" ADD COLUMN "variant_id" text;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "ever_wrong" boolean DEFAULT false NOT NULL;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "bonus_date" date;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "retired_by_parent" boolean DEFAULT false NOT NULL;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "variant_gen_at" timestamp with time zone;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "variant_gen_fails" integer DEFAULT 0 NOT NULL;--> statement-breakpoint
ALTER TABLE "review_variants" ADD CONSTRAINT "review_variants_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE INDEX "review_variants_item_idx" ON "review_variants" USING btree ("item_id");--> statement-breakpoint
-- Data (CONTRACT.md §18.2). A REVIEW_ITEM_MANAGED row with queue.retired = true comes from a RETIRE
-- decision: SKIP_NEXT never sets retired, and a decision that changes nothing writes no row.
UPDATE "review_items" SET "retired_by_parent" = true
WHERE "retired" = true AND "id" IN (
	SELECT "payload"->'queue'->>'itemId' FROM "change_feed"
	WHERE "kind" = 'REVIEW_ITEM_MANAGED' AND "payload"->'queue'->>'retired' = 'true'
);--> statement-breakpoint
UPDATE "review_items" SET "ever_wrong" = true
WHERE "id" IN (SELECT "item_id" FROM "review_attempts" WHERE "verdict" = 'INCORRECT');
