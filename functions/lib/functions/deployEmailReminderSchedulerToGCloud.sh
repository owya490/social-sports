#!/usr/bin/env bash
set -euo pipefail

# Run after you disable the Firebase reminder job. Grant the scheduler service
# account roles/run.invoker on the emailReminderCron service first.
PROJECT_ID=${1:?Supply the project ID}
SERVICE_ACCOUNT=${2:?Supply the scheduler service account email}
REGION=australia-southeast1
JOB_NAME=email-reminder-cron-job

FUNCTION_URL=$(gcloud functions describe emailReminderCron --gen2 \
    --region="$REGION" --project="$PROJECT_ID" --format='value(serviceConfig.uri)')
if [[ -z "$FUNCTION_URL" ]]; then
    echo "Cannot find the emailReminderCron URL." >&2
    exit 1
fi

ACTION=create
if gcloud scheduler jobs describe "$JOB_NAME" --location="$REGION" --project="$PROJECT_ID" >/dev/null 2>&1; then
    ACTION=update
fi

# A retry after a partial run can send duplicate reminders.
gcloud scheduler jobs "$ACTION" http "$JOB_NAME" \
    --schedule="0 12 * * *" \
    --time-zone="Australia/Sydney" \
    --uri="$FUNCTION_URL" \
    --oidc-service-account-email="$SERVICE_ACCOUNT" \
    --oidc-token-audience="$FUNCTION_URL" \
    --http-method=GET \
    --max-retry-attempts=0 \
    --attempt-deadline=540s \
    --project="$PROJECT_ID" \
    --location="$REGION"
