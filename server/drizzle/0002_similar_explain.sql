ALTER TABLE "help_requests" ADD COLUMN "review_item_id" text;--> statement-breakpoint
ALTER TABLE "help_requests" ADD COLUMN "review_session_id" text;--> statement-breakpoint
ALTER TABLE "review_items" ADD COLUMN "similar_of" text;--> statement-breakpoint
CREATE INDEX "help_requests_review_item_idx" ON "help_requests" USING btree ("review_item_id");