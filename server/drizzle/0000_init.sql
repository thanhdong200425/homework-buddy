CREATE TABLE "ai_budget_daily" (
	"day" date PRIMARY KEY NOT NULL,
	"calls" integer NOT NULL
);
--> statement-breakpoint
CREATE TABLE "ai_calls" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"task_id" text NOT NULL,
	"device_id" uuid,
	"kind" text NOT NULL,
	"prompt_version" text NOT NULL,
	"model" text NOT NULL,
	"input_tokens" integer DEFAULT 0 NOT NULL,
	"output_tokens" integer DEFAULT 0 NOT NULL,
	"cost_micro_usd" bigint DEFAULT 0 NOT NULL,
	"duration_ms" integer,
	"ok" boolean,
	"error_code" text,
	"result" jsonb,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"finished_at" timestamp with time zone
);
--> statement-breakpoint
CREATE TABLE "app_events" (
	"id" text PRIMARY KEY NOT NULL,
	"profile_id" text,
	"kind" text NOT NULL,
	"detail" text NOT NULL,
	"app_version" text NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "attempts" (
	"id" text PRIMARY KEY NOT NULL,
	"question_id" text NOT NULL,
	"answer" text NOT NULL,
	"source" text NOT NULL,
	"correct" boolean,
	"at" timestamp with time zone NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "change_feed" (
	"seq" bigserial PRIMARY KEY NOT NULL,
	"decision_id" uuid NOT NULL,
	"kind" text NOT NULL,
	"target_id" text NOT NULL,
	"source" text NOT NULL,
	"payload" jsonb NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "check_sessions" (
	"id" text PRIMARY KEY NOT NULL,
	"profile_id" text NOT NULL,
	"started_at" timestamp with time zone NOT NULL,
	"completed_at" timestamp with time zone,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "devices" (
	"id" uuid PRIMARY KEY DEFAULT gen_random_uuid() NOT NULL,
	"name" text NOT NULL,
	"token_hash" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"last_seen_at" timestamp with time zone,
	"last_sync_at" timestamp with time zone,
	"revoked_at" timestamp with time zone,
	CONSTRAINT "devices_token_hash_unique" UNIQUE("token_hash")
);
--> statement-breakpoint
CREATE TABLE "help_requests" (
	"id" text PRIMARY KEY NOT NULL,
	"profile_id" text NOT NULL,
	"session_id" text,
	"question_id" text,
	"reason" text NOT NULL,
	"status" text NOT NULL,
	"created_at" timestamp with time zone NOT NULL,
	"seen_by_kid" boolean NOT NULL,
	"verdict" text,
	"question_patch" jsonb,
	"note" text,
	"decision_id" uuid,
	"decided_by" text,
	"resolved_at" timestamp with time zone,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "lesson_drafts" (
	"lesson_id" text PRIMARY KEY NOT NULL,
	"image_quality" text NOT NULL,
	"subject" text NOT NULL,
	"title" text NOT NULL,
	"source_text" text NOT NULL,
	"items" jsonb NOT NULL,
	"task_id" text NOT NULL,
	"extracted_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "lesson_pages" (
	"id" text PRIMARY KEY NOT NULL,
	"lesson_id" text NOT NULL,
	"page_order" bigint NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "lessons" (
	"id" text PRIMARY KEY NOT NULL,
	"profile_id" text NOT NULL,
	"subject" text NOT NULL,
	"title" text NOT NULL,
	"source_text" text NOT NULL,
	"status" text NOT NULL,
	"extracted" boolean NOT NULL,
	"created_at" timestamp with time zone NOT NULL,
	"submitted_at" timestamp with time zone,
	"reviewed_at" timestamp with time zone,
	"decision_id" uuid,
	"decided_by" text,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "notifications" (
	"id" bigserial PRIMARY KEY NOT NULL,
	"kind" text NOT NULL,
	"target_id" text NOT NULL,
	"text" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"sent_at" timestamp with time zone,
	"attempts" integer DEFAULT 0 NOT NULL,
	"last_error" text
);
--> statement-breakpoint
CREATE TABLE "photos" (
	"id" text PRIMARY KEY NOT NULL,
	"session_id" text NOT NULL,
	"kind" text NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "profiles" (
	"id" text PRIMARY KEY NOT NULL,
	"nickname" text NOT NULL,
	"grade" integer NOT NULL,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "questions" (
	"id" text PRIMARY KEY NOT NULL,
	"session_id" text NOT NULL,
	"question_index" integer NOT NULL,
	"label" text NOT NULL,
	"type" text NOT NULL,
	"task_text" text NOT NULL,
	"passage_text" text NOT NULL,
	"read_answer" text NOT NULL,
	"math" jsonb NOT NULL,
	"unsure" jsonb NOT NULL,
	"confirmed_answer" text,
	"confirmed_math" jsonb,
	"read_fixed_by_kid" boolean NOT NULL,
	"status" text NOT NULL,
	"outcome" text,
	"help_level" integer NOT NULL,
	"hints" jsonb NOT NULL,
	"message_for_kid" text NOT NULL,
	"wrong_attempts" integer NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "review_attempts" (
	"id" text PRIMARY KEY NOT NULL,
	"session_id" text NOT NULL,
	"item_id" text NOT NULL,
	"answer" text NOT NULL,
	"source" text NOT NULL,
	"verdict" text,
	"note" text NOT NULL,
	"at" timestamp with time zone NOT NULL,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "review_items" (
	"id" text PRIMARY KEY NOT NULL,
	"lesson_id" text NOT NULL,
	"profile_id" text NOT NULL,
	"position" integer NOT NULL,
	"question" text NOT NULL,
	"answer" text NOT NULL,
	"hint" text NOT NULL,
	"criteria" text NOT NULL,
	"source_quote" text NOT NULL,
	"origin" text NOT NULL,
	"box" integer NOT NULL,
	"due_date" date,
	"last_result_correct" boolean,
	"created_order" bigint NOT NULL,
	"src_install" text,
	"src_seq" bigint,
	"updated_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "review_sessions" (
	"id" text PRIMARY KEY NOT NULL,
	"profile_id" text NOT NULL,
	"started_at" timestamp with time zone NOT NULL,
	"completed_at" timestamp with time zone,
	"src_install" text NOT NULL,
	"src_seq" bigint NOT NULL,
	"synced_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
CREATE TABLE "web_sessions" (
	"id_hash" text PRIMARY KEY NOT NULL,
	"email" text NOT NULL,
	"created_at" timestamp with time zone DEFAULT now() NOT NULL,
	"expires_at" timestamp with time zone NOT NULL,
	"last_seen_at" timestamp with time zone DEFAULT now() NOT NULL
);
--> statement-breakpoint
ALTER TABLE "check_sessions" ADD CONSTRAINT "check_sessions_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "help_requests" ADD CONSTRAINT "help_requests_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "lessons" ADD CONSTRAINT "lessons_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "review_items" ADD CONSTRAINT "review_items_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
ALTER TABLE "review_sessions" ADD CONSTRAINT "review_sessions_profile_id_profiles_id_fk" FOREIGN KEY ("profile_id") REFERENCES "public"."profiles"("id") ON DELETE cascade ON UPDATE no action;--> statement-breakpoint
CREATE UNIQUE INDEX "ai_calls_task_idx" ON "ai_calls" USING btree ("task_id");--> statement-breakpoint
CREATE INDEX "ai_calls_created_idx" ON "ai_calls" USING btree ("created_at");--> statement-breakpoint
CREATE INDEX "app_events_at_idx" ON "app_events" USING btree ("at");--> statement-breakpoint
CREATE INDEX "attempts_question_idx" ON "attempts" USING btree ("question_id");--> statement-breakpoint
CREATE UNIQUE INDEX "change_feed_decision_idx" ON "change_feed" USING btree ("decision_id");--> statement-breakpoint
CREATE INDEX "check_sessions_profile_idx" ON "check_sessions" USING btree ("profile_id","started_at");--> statement-breakpoint
CREATE INDEX "help_requests_profile_idx" ON "help_requests" USING btree ("profile_id","created_at");--> statement-breakpoint
CREATE INDEX "help_requests_status_idx" ON "help_requests" USING btree ("status");--> statement-breakpoint
CREATE INDEX "help_requests_question_idx" ON "help_requests" USING btree ("question_id");--> statement-breakpoint
CREATE INDEX "lesson_pages_lesson_idx" ON "lesson_pages" USING btree ("lesson_id","page_order");--> statement-breakpoint
CREATE INDEX "lessons_profile_idx" ON "lessons" USING btree ("profile_id");--> statement-breakpoint
CREATE INDEX "lessons_status_idx" ON "lessons" USING btree ("status");--> statement-breakpoint
CREATE UNIQUE INDEX "notifications_target_idx" ON "notifications" USING btree ("kind","target_id");--> statement-breakpoint
CREATE INDEX "photos_session_idx" ON "photos" USING btree ("session_id");--> statement-breakpoint
CREATE INDEX "questions_session_idx" ON "questions" USING btree ("session_id");--> statement-breakpoint
CREATE INDEX "review_attempts_session_idx" ON "review_attempts" USING btree ("session_id");--> statement-breakpoint
CREATE INDEX "review_attempts_item_idx" ON "review_attempts" USING btree ("item_id");--> statement-breakpoint
CREATE INDEX "review_items_lesson_idx" ON "review_items" USING btree ("lesson_id");--> statement-breakpoint
CREATE INDEX "review_items_profile_idx" ON "review_items" USING btree ("profile_id");--> statement-breakpoint
CREATE INDEX "review_sessions_profile_idx" ON "review_sessions" USING btree ("profile_id","started_at");