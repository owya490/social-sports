#!/bin/bash

# Currently available functions are:
# recurringEventsCron
# cleanupOldFulfilmentSessionsCron
# expirePendingBookingsCron
# pollPendingPyngCheckoutsCron
# completeFulfilmentSession
# globalAppController
# stripeWebhookEndpoint
# explainErrorAlert
# emailReminderCron
# processFulfilmentSession

# Check if the function name is valid and it should be a list of function name and another list of endpoint class name

VALID_FUNCTIONS=(
    "recurringEventsCron"
    "cleanupOldFulfilmentSessionsCron"
    "expirePendingBookingsCron"
    "pollPendingPyngCheckoutsCron"
    "completeFulfilmentSession"
    "globalAppController"
    "stripeWebhookEndpoint"
    "explainErrorAlert"
    "emailReminderCron"
    "processFulfilmentSession"
)

VALID_ENDPOINTS=(
    "com.functions.events.controllers.RecurringEventsCronEndpoint"
    "com.functions.fulfilment.controllers.CleanupOldFulfilmentSessionsCronEndpoint"
    "com.functions.tickets.controllers.ExpirePendingBookingsCronEndpoint"
    "com.functions.fulfilment.controllers.PollPendingPyngCheckoutsCronEndpoint"
    "com.functions.fulfilment.controllers.CompleteFulfilmentSessionEndpoint"
    "com.functions.global.controllers.GlobalAppController"
    "com.functions.stripe.controllers.StripeWebhookEndpoint"
    "com.functions.alerts.controllers.ExplainErrorAlertEndpoint"
    "com.functions.emails.controllers.EmailReminderCronEndpoint"
    "com.functions.fulfilment.controllers.ProcessFulfilmentSessionEndpoint"
)

ERROR_LOG_ALERTS_TOPIC="error-log-alerts"
PROCESS_FULFILMENT_SESSIONS_TOPIC="process-fulfilment-sessions-topic"

# Check for exactly 2 arguments
if [ "$#" -ne 2 ]; then
    echo "Usage: $0 <environment> <function_name>"
    echo "  <environment>: 'dev' or 'prod'"
    echo "  <function_name>: one of ${VALID_FUNCTIONS[@]}"
    exit 1
fi

ENVIRONMENT=$1
FUNCTION_NAME=$2

# Check if the function name is valid by looping through the VALID_FUNCTIONS array and checking if the function name is in the array and also get the index
INDEX=0
for FUNCTION in "${VALID_FUNCTIONS[@]}"; do
    if [ "$FUNCTION" == "$FUNCTION_NAME" ]; then
        ENDPOINT_CLASS_NAME=${VALID_ENDPOINTS[$INDEX]}
        break
    fi
    INDEX=$((INDEX + 1))
done

# Check if the environment is valid
VALID_ENVIRONMENTS=("dev" "prod")
if ! [[ " ${VALID_ENVIRONMENTS[@]} " =~ " ${ENVIRONMENT} " ]]; then
    echo "Invalid environment: $ENVIRONMENT"
    exit 1
fi

TRIGGER_ARGS=(--trigger-http --allow-unauthenticated)
EXTRA_DEPLOY_ARGS=()
if [ "$FUNCTION_NAME" == "explainErrorAlert" ]; then
    TRIGGER_ARGS=(--gen2 --trigger-topic "$ERROR_LOG_ALERTS_TOPIC" --no-allow-unauthenticated)
    EXTRA_DEPLOY_ARGS=(--retry --timeout 120s --max-instances 2 --quiet)
else
    if [ "$ENVIRONMENT" == "dev" ]; then
        FUNCTIONS_KEY_SOURCE=../../functions_key_dev.json
        ENV_SOURCE=../../.env.dev
    else
        FUNCTIONS_KEY_SOURCE=../../functions_key_prod.json
        ENV_SOURCE=../../.env.prod
    fi

    for REQUIRED_FILE in "$FUNCTIONS_KEY_SOURCE" "$ENV_SOURCE"; do
        if [ ! -f "$REQUIRED_FILE" ]; then
            echo "Missing required local deployment file: $REQUIRED_FILE" >&2
            exit 1
        fi
    done

    cp "$FUNCTIONS_KEY_SOURCE" functions_key.json
    cp "$ENV_SOURCE" .env
fi

# project name is socialsports-44162 for dev and socialsportsprod for prod
if [ "$ENVIRONMENT" == "dev" ]; then
    PROJECT_NAME="socialsports-44162"
else
    PROJECT_NAME="socialsportsprod"
fi

if [ "$ENVIRONMENT" == "prod" ] && [ "$FUNCTION_NAME" == "globalAppController" ]; then
    EXTRA_DEPLOY_ARGS=(
        --concurrency 80
        --min-instances 1
        --max-instances 5
        --cpu 1
    )
elif [ "$ENVIRONMENT" == "prod" ] && [ "$FUNCTION_NAME" == "stripeWebhookEndpoint" ]; then
    EXTRA_DEPLOY_ARGS=(
        --concurrency 1
        --min-instances 0
        --max-instances 5
        --cpu 0.5
    )
fi

# Matches the Python email_reminder timeout_sec=540.
# Only the scheduler service account may call this function.
if [ "$FUNCTION_NAME" == "emailReminderCron" ]; then
    TRIGGER_ARGS=(--trigger-http --no-allow-unauthenticated)
    EXTRA_DEPLOY_ARGS=(--timeout 540s)
fi

if [ "$FUNCTION_NAME" == "processFulfilmentSession" ]; then
    TRIGGER_ARGS=(--gen2 --trigger-topic "$PROCESS_FULFILMENT_SESSIONS_TOPIC" --retry --no-allow-unauthenticated)
fi

echo "Deploying $FUNCTION_NAME (Entry point: $ENDPOINT_CLASS_NAME) to $ENVIRONMENT under project $PROJECT_NAME"

gcloud functions deploy $FUNCTION_NAME \
    --entry-point $ENDPOINT_CLASS_NAME \
    --runtime java17 \
    "${TRIGGER_ARGS[@]}" \
    --region australia-southeast1 \
    --project $PROJECT_NAME \
    --set-env-vars PROJECT_NAME=$PROJECT_NAME \
    --memory 512 \
    "${EXTRA_DEPLOY_ARGS[@]}" # uses 512 MiB of memory, which is greater than the the lower tier of 256
deploy_status=$?

# A previous public deploy leaves the allUsers invoker binding in place.
if [ "$FUNCTION_NAME" == "emailReminderCron" ] && [ "$deploy_status" -eq 0 ]; then
    if gcloud functions get-iam-policy "$FUNCTION_NAME" \
        --region australia-southeast1 \
        --project "$PROJECT_NAME" \
        --format=json | grep -q '"allUsers"'; then
        gcloud functions remove-iam-policy-binding "$FUNCTION_NAME" \
            --region australia-southeast1 \
            --project "$PROJECT_NAME" \
            --member=allUsers \
            --role=roles/cloudfunctions.invoker \
            --quiet
        deploy_status=$?
    fi
fi

exit "$deploy_status"
