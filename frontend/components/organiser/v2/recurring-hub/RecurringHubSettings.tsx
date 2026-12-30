"use client";

import {
  EventHubPreferenceRow,
  EventHubSavingIndicator,
  EventHubSettingTile,
  EventHubSettingTileRow,
  EventHubStage,
} from "@/components/organiser/v2/event-hub/EventHubStage";
import { useSettingsAutosave } from "@/components/organiser/v2/event-hub/useSettingsAutosave";
import { ConnectStripeCta } from "@/components/organiser/v2/settings/ConnectStripeCta";
import { useUser } from "@/components/utility/UserContext";
import { NewEventData } from "@/interfaces/EventTypes";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import {
  clampMaxTicketsPerTransaction,
  getOrganiserMaxTicketsPerTransactionLimit,
  getTicketCountOptions,
} from "@/services/src/events/eventsUtils/ticketLimits";
import { isStripeAccountActive } from "@/services/src/stripe/stripeUtils";
import { WAITLIST_ENABLED } from "@/services/src/waitlist/waitlistService";
import { isFreeEvent } from "@/utilities/priceUtils";
import {
  CheckBadgeIcon,
  CreditCardIcon,
  QueueListIcon,
  TicketIcon,
} from "@heroicons/react/24/outline";
import { ReactNode, useId } from "react";
import Skeleton from "react-loading-skeleton";
import { RecurringSeriesStatus } from "./recurringHubTypes";

type RecurringHubSettingsProps = {
  loading: boolean;
  readOnly?: boolean;
  onSave: (data: Partial<NewEventData>) => Promise<void>;
  paused: boolean;
  setPaused: (value: boolean) => void;
  seriesStatus: RecurringSeriesStatus;
  onManageSchedule: () => void;
  paymentsActive: boolean;
  setPaymentsActive: (value: boolean) => void;
  stripeFeeToCustomer: boolean;
  setStripeFeeToCustomer: (value: boolean) => void;
  promotionalCodesEnabled: boolean;
  setPromotionalCodesEnabled: (value: boolean) => void;
  hideVacancy: boolean;
  setHideVacancy: (value: boolean) => void;
  waitlistEnabled: boolean;
  setWaitlistEnabled: (value: boolean) => void;
  bookingApprovalEnabled: boolean;
  setBookingApprovalEnabled: (value: boolean) => void;
  showAttendeesOnEventPage: boolean;
  setShowAttendeesOnEventPage: (value: boolean) => void;
  maxTicketsPerTransaction: number;
  setMaxTicketsPerTransaction: (n: number) => void;
  eventCapacity: number;
  eventPrice: number;
};

function SettingsGroup({
  title,
  children,
  flush,
}: {
  title: string;
  children: ReactNode;
  flush?: boolean;
}) {
  return (
    <section className="pt-6 first:pt-0">
      <h3 className="text-sm font-semibold text-foreground font-sans mb-1">{title}</h3>
      {flush ? (
        <div className="border-t border-border">{children}</div>
      ) : (
        <div className="divide-y divide-border border-t border-border">{children}</div>
      )}
    </section>
  );
}

export function RecurringHubSettings({
  loading,
  readOnly = false,
  onSave,
  paused,
  setPaused,
  seriesStatus,
  onManageSchedule,
  paymentsActive,
  setPaymentsActive,
  stripeFeeToCustomer,
  setStripeFeeToCustomer,
  promotionalCodesEnabled,
  setPromotionalCodesEnabled,
  hideVacancy,
  setHideVacancy,
  waitlistEnabled,
  setWaitlistEnabled,
  bookingApprovalEnabled,
  setBookingApprovalEnabled,
  showAttendeesOnEventPage,
  setShowAttendeesOnEventPage,
  maxTicketsPerTransaction,
  setMaxTicketsPerTransaction,
  eventCapacity,
  eventPrice,
}: RecurringHubSettingsProps) {
  const { status: saveStatus, isSaving, run: runSave, retry: retrySave } = useSettingsAutosave();
  const editingDisabled = readOnly || isSaving;
  const { user } = useUser();
  const isFree = isFreeEvent(eventPrice);
  const maxTicketsAllowed = getOrganiserMaxTicketsPerTransactionLimit(eventCapacity);
  const stripeReady = isStripeAccountActive(user.stripeAccountActive);
  const paymentsLockedDescription = "Connect Stripe to enable this setting.";
  const bookingHelpId = useId();
  // People cannot book a new session while this is off, paused or not.
  const acceptsBookings = stripeReady && paymentsActive;
  const acceptTitle = isFree ? "Accept bookings" : "Accept payments";

  if (loading) {
    return (
      <EventHubStage className="space-y-4">
        <Skeleton height={20} width="70%" />
        <Skeleton count={4} height={48} />
      </EventHubStage>
    );
  }

  const save = (data: Partial<NewEventData>, apply: () => void, rollback: () => void) => {
    if (readOnly) return;

    return runSave({
      apply,
      rollback,
      persist: async () => {
        try {
          await onSave(data);
        } catch (error) {
          if (!(error instanceof ConflictError)) throw error;
          // The page explains the conflict, so restore the value without a second error.
          rollback();
        }
      },
    });
  };

  const persistToggle =
    (setLocal: (v: boolean) => void, key: keyof NewEventData) => (next: boolean) => {
      void save(
        { [key]: next } as Partial<NewEventData>,
        () => setLocal(next),
        () => setLocal(!next)
      );
    };

  const persistMaxTickets = (next: number) => {
    const clamped = clampMaxTicketsPerTransaction(next, eventCapacity);
    const previous = maxTicketsPerTransaction;
    void save(
      { maxTicketsPerTransaction: clamped },
      () => setMaxTicketsPerTransaction(clamped),
      () => setMaxTicketsPerTransaction(previous)
    );
  };

  return (
    <EventHubStage>
      {!readOnly && <EventHubSavingIndicator status={saveStatus} onRetry={retrySave} />}

      <p className="mb-6 text-sm text-foreground-secondary font-sans leading-relaxed">
        These settings apply to new sessions only. Sessions that exist stay the same.
      </p>
      <div className="space-y-2">
        <SettingsGroup title="Registration" flush>
          <EventHubSettingTileRow className="items-start">
            <div className="flex w-full min-w-0 flex-none flex-col sm:w-auto sm:min-w-[12rem] sm:flex-1">
              <EventHubSettingTile
                title="Bookings on new sessions"
                descriptionId={bookingHelpId}
                icon={<TicketIcon />}
                tone="green"
                checked={!paused}
                disabled={editingDisabled}
                locked={seriesStatus !== "active"}
                onLabel={acceptsBookings ? "Open" : "Not paused"}
                offLabel="Paused"
                onChange={(open) => persistToggle(setPaused, "paused")(!open)}
              />
              <div className="mt-1 flex flex-wrap items-center gap-x-3">
                <p id={bookingHelpId} className="text-xs text-foreground-secondary font-sans leading-relaxed">
                  {seriesStatus === "active"
                    ? acceptsBookings
                      ? "Pausing bookings does not stop session creation."
                      : `People cannot book while "${acceptTitle}" is off.`
                    : seriesStatus === "inactive"
                      ? "Series inactive."
                      : "Status unavailable."}
                </p>
                {!readOnly && seriesStatus !== "active" ? (
                  <button
                    type="button"
                    onClick={seriesStatus === "inactive" ? onManageSchedule : () => window.location.reload()}
                    className="inline-flex min-h-11 items-center text-xs font-medium text-foreground font-sans underline underline-offset-4 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
                  >
                    {seriesStatus === "inactive" ? "Extend schedule" : "Reload page"}
                  </button>
                ) : null}
              </div>
            </div>
            <EventHubSettingTile
              title={acceptTitle}
              description={
                !stripeReady
                  ? paymentsLockedDescription
                  : isFree
                    ? "Allow customers to book spots on new sessions."
                    : "Allow customers to purchase paid tickets on new sessions."
              }
              icon={isFree ? <TicketIcon /> : <CreditCardIcon />}
              tone="stripe"
              checked={acceptsBookings}
              disabled={!stripeReady || editingDisabled}
              onLabel="On"
              offLabel="Off"
              onChange={persistToggle(setPaymentsActive, "paymentsActive")}
            />
            <EventHubSettingTile
              title="Booking approval"
              description={
                stripeReady
                  ? "Require manual approval before bookings are confirmed."
                  : paymentsLockedDescription
              }
              icon={<CheckBadgeIcon />}
              tone="blue"
              checked={stripeReady && bookingApprovalEnabled}
              disabled={!stripeReady || editingDisabled}
              onLabel="On"
              offLabel="Off"
              onChange={persistToggle(setBookingApprovalEnabled, "bookingApprovalEnabled")}
            />
            {WAITLIST_ENABLED ? (
              <EventHubSettingTile
                title="Waitlist"
                description="Allow customers to join a waitlist when a session is full."
                icon={<QueueListIcon />}
                tone="sky"
                checked={waitlistEnabled}
                disabled={editingDisabled}
                onLabel="On"
                offLabel="Off"
                onChange={persistToggle(setWaitlistEnabled, "waitlistEnabled")}
              />
            ) : null}
          </EventHubSettingTileRow>
          {!stripeReady ? <ConnectStripeCta className="mt-3 mb-1" /> : null}
        </SettingsGroup>

        {!isFree ? (
          <SettingsGroup title="Checkout">
            <EventHubPreferenceRow
              title="Pass Stripe fee to customer"
              description="Add card surcharges and Stripe fees at checkout for the customer to pay."
              checked={stripeFeeToCustomer}
              disabled={!stripeReady || editingDisabled}
              onChange={persistToggle(setStripeFeeToCustomer, "stripeFeeToCustomer")}
            />
            <EventHubPreferenceRow
              title="Promotional codes"
              description="Let customers apply promotional codes at checkout."
              checked={promotionalCodesEnabled}
              disabled={!stripeReady || editingDisabled}
              onChange={persistToggle(setPromotionalCodesEnabled, "promotionalCodesEnabled")}
            />
          </SettingsGroup>
        ) : null}

        <SettingsGroup title="Visibility">
          <EventHubPreferenceRow
            title="Hide vacancy"
            description="Hide remaining ticket count on the public event page."
            checked={hideVacancy}
            disabled={editingDisabled}
            onChange={persistToggle(setHideVacancy, "hideVacancy")}
          />
          <EventHubPreferenceRow
            title="Show attendees on event page"
            description="Display registered attendees on the public listing."
            checked={showAttendeesOnEventPage}
            disabled={editingDisabled}
            onChange={persistToggle(setShowAttendeesOnEventPage, "showAttendeesOnEventPage")}
          />
        </SettingsGroup>

        <SettingsGroup title="Limits">
          <div className="flex flex-col sm:flex-row sm:items-start gap-3 py-4">
            <div className="min-w-0 flex-1">
              <p className="text-sm font-semibold text-foreground font-sans">Max tickets per transaction</p>
              <p className="mt-1 text-xs text-foreground-muted font-sans leading-relaxed">
                Cap how many tickets one customer can buy at once (up to {maxTicketsAllowed} for this
                series).
              </p>
            </div>
            <label className="shrink-0">
              <span className="sr-only">Max tickets per transaction</span>
              <select
                value={maxTicketsPerTransaction}
                onChange={(e) => persistMaxTickets(Number(e.target.value))}
                disabled={editingDisabled}
                className="rounded-xl border border-border bg-background py-2 pl-3 pr-9 text-sm font-medium text-foreground font-sans focus:outline-none focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-60"
              >
                {getTicketCountOptions(maxTicketsAllowed).map((count) => (
                  <option key={count} value={count}>
                    {count}
                  </option>
                ))}
              </select>
            </label>
          </div>
        </SettingsGroup>
      </div>
    </EventHubStage>
  );
}
