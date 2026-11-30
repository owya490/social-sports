#!/usr/bin/env bash
set -euo pipefail

# Usage: ./deployEmailReminderSchedulerToGCloud.sh <project_id> <region> <function_url>
# Defaults for dev if not provided.
# Schedule matches the Python email_reminder function: every day at 12:00 Australia/Sydney.
# The function timeout is 540s, so the scheduler attempt deadline matches it.
# Retries stay off so a failed or slow run cannot send the same reminders again.
PROJECT_ID=${1:-socialsports-44162}
REGION=${2:-australia-southeast1}
FUNCTION_URL=${3:-"https://australia-southeast1-socialsports-44162.cloudfunctions.net/emailReminderCron"}

JOB_NAME=email-reminder-cron-job

if gcloud scheduler jobs describe "$JOB_NAME" --location="$REGION" --project "$PROJECT_ID" >/dev/null 2>&1; then
  echo "Updating existing scheduler job: $JOB_NAME"
  gcloud scheduler jobs update http "$JOB_NAME" \
    --schedule="0 12 * * *" \
    --time-zone="Australia/Sydney" \
    --uri="$FUNCTION_URL" \
    --http-method=GET \
    --attempt-deadline=540s \
    --max-retry-attempts=0 \
    --project "$PROJECT_ID" \
    --location="$REGION"
else
  echo "Creating scheduler job: $JOB_NAME"
  gcloud scheduler jobs create http "$JOB_NAME" \
    --schedule="0 12 * * *" \
    --time-zone="Australia/Sydney" \
    --uri="$FUNCTION_URL" \
    --http-method=GET \
    --attempt-deadline=540s \
    --max-retry-attempts=0 \
    --project "$PROJECT_ID" \
    --location="$REGION"
fi
