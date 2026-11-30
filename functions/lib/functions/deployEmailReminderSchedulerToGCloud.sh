#!/usr/bin/env bash
set -euo pipefail

# Usage: ./deployEmailReminderSchedulerToGCloud.sh <project_id> <region> <function_url>
# Defaults for dev if not provided
PROJECT_ID=${1:-socialsports-44162}
REGION=${2:-australia-southeast1}
FUNCTION_URL=${3:-"https://australia-southeast1-socialsports-44162.cloudfunctions.net/emailReminderCron"}

JOB_NAME=email-reminder-job

# Two schedules would send every reminder twice. A failed list must stop the script, so do not hide its errors.
PYTHON_JOB=$(gcloud scheduler jobs list --location="$REGION" --project "$PROJECT_ID" \
  --filter="name~email_reminder" --format="value(name)")
if [ -n "$PYTHON_JOB" ]; then
  echo "WARNING: $PYTHON_JOB still sends reminders, so $JOB_NAME was not deployed."
  echo "Delete the Python function, then run this script again:"
  echo "  firebase functions:delete email_reminder --region $REGION --project $PROJECT_ID"
  exit 0
fi

# The function is private. The default compute service account must hold roles/run.invoker or an Editor role.
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')
INVOKER_SA="${PROJECT_NUMBER}-compute@developer.gserviceaccount.com"

# Create or update Cloud Scheduler job to hit the endpoint every day at 12:00
if gcloud scheduler jobs describe "$JOB_NAME" --location="$REGION" --project "$PROJECT_ID" >/dev/null 2>&1; then
  echo "Updating existing scheduler job: $JOB_NAME"
  gcloud scheduler jobs update http "$JOB_NAME" \
    --schedule="0 12 * * *" \
    --time-zone="Australia/Sydney" \
    --uri="$FUNCTION_URL" \
    --http-method=GET \
    --attempt-deadline=540s \
    --oidc-service-account-email="$INVOKER_SA" \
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
    --oidc-service-account-email="$INVOKER_SA" \
    --project "$PROJECT_ID" \
    --location="$REGION"
fi
