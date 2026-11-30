#!/usr/bin/env bash
set -euo pipefail

# Usage: ./deployEmailReminderSchedulerToGCloud.sh <project_id> <region> <function_url>
# Defaults for dev if not provided.
# Deploy emailReminderCron first. That deploy rejects unauthenticated calls.
# This script creates the scheduler identity, grants invoke on that function only,
# and sends an OIDC token. The token audience must be the function URL.
# Schedule matches the Python email_reminder function: every day at 12:00 Australia/Sydney.
# The function timeout is 540s, so the scheduler attempt deadline matches it.
# Retries stay off so a failed or slow run cannot send the same reminders again.
PROJECT_ID=${1:-socialsports-44162}
REGION=${2:-australia-southeast1}
FUNCTION_URL=${3:-"https://australia-southeast1-socialsports-44162.cloudfunctions.net/emailReminderCron"}

FUNCTION_NAME=emailReminderCron
JOB_NAME=email-reminder-cron-job
SCHEDULER_SA_NAME=email-reminder-scheduler
SCHEDULER_SA_EMAIL="${SCHEDULER_SA_NAME}@${PROJECT_ID}.iam.gserviceaccount.com"

gcloud services enable cloudscheduler.googleapis.com --project "$PROJECT_ID"

if ! gcloud iam service-accounts describe "$SCHEDULER_SA_EMAIL" --project "$PROJECT_ID" >/dev/null 2>&1; then
  echo "Creating scheduler service account: $SCHEDULER_SA_EMAIL"
  gcloud iam service-accounts create "$SCHEDULER_SA_NAME" \
    --display-name="Email reminder scheduler" \
    --project "$PROJECT_ID"
fi

# Cloud Scheduler can mint an OIDC token only when its service agent may act as this account.
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')
SCHEDULER_AGENT="service-${PROJECT_NUMBER}@gcp-sa-cloudscheduler.iam.gserviceaccount.com"
gcloud iam service-accounts add-iam-policy-binding "$SCHEDULER_SA_EMAIL" \
  --project "$PROJECT_ID" \
  --member="serviceAccount:${SCHEDULER_AGENT}" \
  --role="roles/iam.serviceAccountTokenCreator" \
  --quiet

# 1st gen uses Cloud Functions invoker. 2nd gen uses Cloud Run invoker.
FUNCTION_ENV=$(gcloud functions describe "$FUNCTION_NAME" \
  --region="$REGION" \
  --project "$PROJECT_ID" \
  --format='value(environment)' || true)

if [ "$FUNCTION_ENV" = "GEN_2" ]; then
  RUN_SERVICE=$(printf '%s' "$FUNCTION_NAME" | tr '[:upper:]' '[:lower:]')
  echo "Granting roles/run.invoker on $RUN_SERVICE to $SCHEDULER_SA_EMAIL"
  gcloud run services add-iam-policy-binding "$RUN_SERVICE" \
    --region="$REGION" \
    --project "$PROJECT_ID" \
    --member="serviceAccount:${SCHEDULER_SA_EMAIL}" \
    --role="roles/run.invoker" \
    --quiet
  if gcloud run services get-iam-policy "$RUN_SERVICE" \
      --region="$REGION" \
      --project "$PROJECT_ID" \
      --format=json | grep -q '"allUsers"'; then
    gcloud run services remove-iam-policy-binding "$RUN_SERVICE" \
      --region="$REGION" \
      --project "$PROJECT_ID" \
      --member=allUsers \
      --role="roles/run.invoker" \
      --quiet
  fi
else
  echo "Granting roles/cloudfunctions.invoker on $FUNCTION_NAME to $SCHEDULER_SA_EMAIL"
  gcloud functions add-iam-policy-binding "$FUNCTION_NAME" \
    --region="$REGION" \
    --project "$PROJECT_ID" \
    --member="serviceAccount:${SCHEDULER_SA_EMAIL}" \
    --role="roles/cloudfunctions.invoker" \
    --quiet
  if gcloud functions get-iam-policy "$FUNCTION_NAME" \
      --region="$REGION" \
      --project "$PROJECT_ID" \
      --format=json | grep -q '"allUsers"'; then
    gcloud functions remove-iam-policy-binding "$FUNCTION_NAME" \
      --region="$REGION" \
      --project "$PROJECT_ID" \
      --member=allUsers \
      --role="roles/cloudfunctions.invoker" \
      --quiet
  fi
fi

OIDC_ARGS=(
  --oidc-service-account-email="$SCHEDULER_SA_EMAIL"
  --oidc-token-audience="$FUNCTION_URL"
)

if gcloud scheduler jobs describe "$JOB_NAME" --location="$REGION" --project "$PROJECT_ID" >/dev/null 2>&1; then
  echo "Updating existing scheduler job: $JOB_NAME"
  gcloud scheduler jobs update http "$JOB_NAME" \
    --schedule="0 12 * * *" \
    --time-zone="Australia/Sydney" \
    --uri="$FUNCTION_URL" \
    --http-method=GET \
    --attempt-deadline=540s \
    --max-retry-attempts=0 \
    "${OIDC_ARGS[@]}" \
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
    "${OIDC_ARGS[@]}" \
    --project "$PROJECT_ID" \
    --location="$REGION"
fi
