import { formatSeriesDate } from "@/components/organiser/v2/recurring-hub/seriesSchedule";
import { EventHubGhostButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { Frequency, NewRecurrenceFormData } from "@/interfaces/RecurringEventTypes";
import { dateYmdInLocalToDate, formatDateInLocalYmd } from "@/services/src/datetimeUtils";
import { MAX_CREATE_DAYS_BEFORE } from "@/services/src/recurringEvents/recurringEventsConstants";
import {
  addDays,
  addMonthsClamped,
  createDate,
  DUE_RULE_TIME_ZONE,
  dueRuleToday,
  generatePatternDates,
  MAX_SCHEDULED_DATES,
  newSeriesPattern,
  sessionStartInstant,
} from "@/services/src/recurringEvents/recurrenceDates";
import { Radio, Switch } from "@mantine/core";
import { Option, Select } from "@material-tailwind/react";
import { Timestamp } from "firebase/firestore";
import { FormEvent, useState } from "react";
import { RecurringEventsPreviewTable } from "./RecurringEventsPreviewTable";
import "./form.css";

// The first session also takes a scheduled date.
export const MAX_RECURRENCE_AMOUNT = MAX_SCHEDULED_DATES - 1;

// A date input gives an empty string or a five-digit year while the organiser types.
function previewDates(frequency: Frequency, startDate: string, recurrenceAmount: number): string[] {
  try {
    return generatePatternDates(newSeriesPattern(frequency, startDate, recurrenceAmount));
  } catch {
    return [];
  }
}

/** The nightly job creates a session at 00:00 Sydney time, which can be the day before in another time zone. */
export function createdNote(date: string, createDaysBefore: number, now = new Date()): string {
  const day = createDate(date, createDaysBefore);
  if (day <= dueRuleToday(now)) return "Created immediately";
  const jobStart = sessionStartInstant(day, "00:00", DUE_RULE_TIME_ZONE);
  return `Will be created ${formatSeriesDate(formatDateInLocalYmd(jobStart), "short")}`;
}

/** Why `date` cannot join the dates of a new series. The first session is on `startDate`. */
export function newDateRefusal(
  date: string,
  { dates, patternDates, startDate, today }: { dates: string[]; patternDates: string[]; startDate: string; today: string }
): string | undefined {
  try {
    addDays(date, 0);
  } catch {
    return "Choose a valid date.";
  }
  if (dates.includes(date)) return "That date is already in the series.";
  if (date < today) return "That date is in the past.";
  // The first session is the one that people see when the organiser creates the series.
  if (date <= startDate) return `Choose a date after the first session, ${formatSeriesDate(startDate, "long")}.`;
  // A far year is a typing error.
  const latest = addMonthsClamped(today, 24);
  if (date > latest && !patternDates.includes(date)) {
    return `Choose a date no later than ${formatSeriesDate(latest, "long")}.`;
  }
  if (dates.length >= MAX_SCHEDULED_DATES) {
    return `A series cannot have more than ${MAX_SCHEDULED_DATES} scheduled dates.`;
  }
}

interface RecurringEventsFormProps {
  startDate: string;
  newRecurrenceData: NewRecurrenceFormData;
  setRecurrenceData: (data: NewRecurrenceFormData) => void;
  /** When true, skip the enable switch — parent owns enabling (e.g. create modal). */
  hideEnableSwitch?: boolean;
  /** Tells the parent which date is in the "Extra session date" field and not yet added. */
  onPendingDateChange?: (date: string) => void;
}

export const RecurringEventsForm = ({
  startDate,
  newRecurrenceData,
  setRecurrenceData,
  hideEnableSwitch = false,
  onPendingDateChange,
}: RecurringEventsFormProps) => {
  const { frequency, recurrenceAmount, dates: chosenDates } = newRecurrenceData;
  const patternDates = previewDates(frequency, startDate, recurrenceAmount);
  const seriesDates = patternDates.length ? chosenDates ?? patternDates : [];
  const recurrenceDates = seriesDates.map((date) => Timestamp.fromDate(dateYmdInLocalToDate(date)));
  const [newDate, setNewDate] = useState("");
  // The count makes a repeated message a new one, so that a screen reader says it again.
  const [dateNote, setDateNote] = useState<{ text: string; refused?: boolean; count: number }>();
  const [resetNote, setResetNote] = useState("");

  const announce = (text: string, refused?: boolean) =>
    setDateNote((current) => ({ text, refused, count: (current?.count ?? 0) + 1 }));

  const changeNewDate = (date: string) => {
    setNewDate(date);
    onPendingDateChange?.(date);
  };

  // Added and removed dates belong to one pattern, so another pattern starts again without them.
  const changePattern = (changes: Partial<Pick<NewRecurrenceFormData, "frequency" | "recurrenceAmount">>) => {
    const next = { ...newRecurrenceData, ...changes };
    if (next.frequency === frequency && next.recurrenceAmount === recurrenceAmount) return;
    if (chosenDates) {
      delete next.dates;
      setDateNote(undefined);
      setResetNote("Your date changes were removed. Check the session dates.");
    }
    setRecurrenceData(next);
  };

  const setDates = (dates: string[]) => {
    const next: NewRecurrenceFormData = { ...newRecurrenceData, dates };
    if (dates.join() === patternDates.join()) delete next.dates;
    setResetNote("");
    setRecurrenceData(next);
  };

  const removeDate = (date: Timestamp) => {
    const key = formatDateInLocalYmd(date.toDate());
    setDates(seriesDates.filter((other) => other !== key));
    announce(`Removed ${formatSeriesDate(key, "long")}. To get it back, add the date again.`);
  };

  const addDate = (event: FormEvent) => {
    event.preventDefault();
    const refusal = newDateRefusal(newDate, {
      dates: seriesDates,
      patternDates,
      startDate,
      today: formatDateInLocalYmd(),
    });
    if (refusal) {
      announce(refusal, true);
      return;
    }
    setDates([...seriesDates, newDate].sort());
    announce(`Added ${formatSeriesDate(newDate, "long")}.`);
    changeNewDate("");
  };

  const handleRecurrenceEnabledChange = (value: boolean) => {
    setRecurrenceData({
      ...newRecurrenceData,
      recurrenceEnabled: value,
    });
  };

  const handleRecurrenceFrequencyChange = (value: Frequency) => {
    changePattern({ frequency: value });
  };

  const handleRecurrenceAmountChange = (value: string | undefined) => {
    changePattern({ recurrenceAmount: value === undefined ? 1 : parseInt(value) });
  };

  const handleCreateDaysBeforeChange = (value: string | undefined) => {
    setRecurrenceData({
      ...newRecurrenceData,
      createDaysBefore: value === undefined ? 1 : parseInt(value),
    });
  };

  const showConfig = hideEnableSwitch || newRecurrenceData.recurrenceEnabled;

  const clubhouseSelectClass =
    "w-full rounded-xl border border-border bg-background px-3 py-2.5 text-sm text-foreground font-sans focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus";

  const clubhouseConfig = showConfig && hideEnableSwitch && (
    <div className="space-y-4 mt-4">
      <fieldset>
        <legend className="text-xs font-medium text-foreground-muted font-sans mb-2">Frequency</legend>
        <div className="flex flex-wrap gap-2">
          {[
            { value: Frequency.WEEKLY, label: "Weekly" },
            { value: Frequency.FORTNIGHTLY, label: "Fortnightly" },
            { value: Frequency.MONTHLY, label: "Monthly" },
          ].map((opt) => {
            const active = newRecurrenceData.frequency === opt.value;
            return (
              <button
                key={opt.value}
                type="button"
                aria-pressed={active}
                onClick={() => handleRecurrenceFrequencyChange(opt.value)}
                className={`rounded-xl border px-3 py-1.5 text-sm font-medium font-sans transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
                  active
                    ? "border-foreground bg-surface-muted text-foreground"
                    : "border-border bg-background text-foreground-secondary hover:bg-surface-hover"
                }`}
              >
                {opt.label}
              </button>
            );
          })}
        </div>
        <p className="mt-2 text-xs text-foreground-muted font-sans">You can remove or add single dates below.</p>
      </fieldset>
      <div>
        <label htmlFor="recurrence-amount" className="block text-xs font-medium text-foreground-muted font-sans mb-1.5">
          Number of sessions
        </label>
        <select
          id="recurrence-amount"
          className={clubhouseSelectClass}
          value={newRecurrenceData.recurrenceAmount.toString()}
          onChange={(e) => handleRecurrenceAmountChange(e.target.value)}
        >
          {[...Array(MAX_RECURRENCE_AMOUNT).keys()].map((value, idx) => {
            value += 1;
            return (
              <option key={`numberOfRecurrence-option-${idx}`} value={`${value}`}>
                {`${value + 1} sessions`}
              </option>
            );
          })}
        </select>
        {/* Always on the page, so that a screen reader announces each new message. */}
        <p role="status" className={resetNote ? "mt-1.5 text-sm text-foreground font-sans" : "sr-only"}>
          {resetNote}
        </p>
      </div>
      <div>
        <label
          htmlFor="recurrence-days-before"
          className="block text-xs font-medium text-foreground-muted font-sans mb-1.5"
        >
          Create sessions (days before)
        </label>
        <select
          id="recurrence-days-before"
          aria-describedby="recurrence-days-before-note"
          className={clubhouseSelectClass}
          value={newRecurrenceData.createDaysBefore.toString()}
          onChange={(e) => handleCreateDaysBeforeChange(e.target.value)}
        >
          {[...Array(MAX_CREATE_DAYS_BEFORE).keys()].map((value, idx) => {
            value += 1;
            return (
              <option key={`maxPriorEventCreate-option-${idx}`} value={`${value}`}>
                {value === 1 ? "1 day" : `${value} days`}
              </option>
            );
          })}
        </select>
        <p id="recurrence-days-before-note" className="mt-2 text-xs text-foreground-muted font-sans">
          People can book a session only after it is created.
        </p>
      </div>
    </div>
  );

  return (
    <>
      {/* The create panel is too narrow to show the settings and the dates side by side. */}
      <div className={hideEnableSwitch ? "space-y-4" : "md:grid grid-cols-2 md:space-x-6"}>
        <div>
          {!hideEnableSwitch ? (
            <>
              <label className="text-black text-lg font-semibold">Recurring Events</label>
              <Switch
                color="teal"
                label="Enable Recurrence for this Event"
                size="sm"
                className="my-4"
                checked={newRecurrenceData.recurrenceEnabled}
                onChange={(event) => {
                  handleRecurrenceEnabledChange(event.currentTarget.checked);
                }}
              />
            </>
          ) : (
            <label className="text-foreground text-base font-semibold font-sans">Recurrence settings</label>
          )}
          {hideEnableSwitch ? (
            clubhouseConfig
          ) : (
            showConfig && (
              <>
                {/* Styled in ./form.css to make it black and no ring border on focus */}
                <Radio.Group
                  value={newRecurrenceData.frequency}
                  onChange={handleRecurrenceFrequencyChange}
                  name="recurrenceFrequency"
                  label="Select your Recurrence Frequency"
                  description="This is how frequent your event will be re-created."
                  withAsterisk
                  color="dark"
                >
                  <Radio value={Frequency.WEEKLY} label="Weekly" color="dark" variant="outline" />
                  <Radio value={Frequency.FORTNIGHTLY} label="Fortnightly" color="dark" variant="outline" />
                  <Radio value={Frequency.MONTHLY} label="Monthly" color="dark" variant="outline" />
                </Radio.Group>
                <div className="my-4" id="recurrenceSelectors">
                  <Select
                    size="md"
                    label="Number of sessions"
                    value={newRecurrenceData.recurrenceAmount.toString()}
                    onChange={handleRecurrenceAmountChange}
                  >
                    {[...Array(MAX_RECURRENCE_AMOUNT).keys()].map((value, idx) => {
                      value += 1;
                      return (
                        <Option key={`numberOfRecurrence-option-${idx}`} value={`${value}`}>
                          {`${value + 1} sessions`}
                        </Option>
                      );
                    })}
                  </Select>
                </div>

                <div className="my-4" id="recurrenceSelectors">
                  <Select
                    size="md"
                    label="Create sessions (days before)"
                    value={newRecurrenceData.createDaysBefore.toString()}
                    onChange={handleCreateDaysBeforeChange}
                  >
                    {[...Array(MAX_CREATE_DAYS_BEFORE).keys()].map((value, idx) => {
                      value += 1;
                      return (
                        <Option key={`maxPriorEventCreate-option-${idx}`} value={`${value}`}>
                          {value === 1 ? "1 day" : `${value} days`}
                        </Option>
                      );
                    })}
                  </Select>
                </div>
              </>
            )
          )}
        </div>
        <div>
          {hideEnableSwitch && chosenDates && (
            <p className="mb-2 text-sm text-foreground font-sans">
              With your changes, this series has {seriesDates.length} {seriesDates.length === 1 ? "session" : "sessions"}.
            </p>
          )}
          {showConfig && (
            <div className="flex items-center h-full">
              <RecurringEventsPreviewTable
                recurrenceDates={recurrenceDates}
                createdNote={(date) => createdNote(formatDateInLocalYmd(date.toDate()), newRecurrenceData.createDaysBefore)}
                onRemove={hideEnableSwitch ? removeDate : undefined}
              />
            </div>
          )}
          {hideEnableSwitch && seriesDates.length > 0 && (
            <form noValidate onSubmit={addDate} className="mt-3 font-sans">
              <div className="flex flex-wrap items-end gap-2">
                <label className="min-w-0 flex-1 text-xs font-medium text-foreground-muted">
                  Extra session date
                  <input
                    type="date"
                    min={addDays(startDate, 1)}
                    value={newDate}
                    className={`mt-1.5 ${clubhouseSelectClass}`}
                    onChange={(event) => {
                      changeNewDate(event.target.value);
                      setDateNote(undefined);
                    }}
                  />
                </label>
                <EventHubGhostButton type="submit" className="py-2.5">Add date</EventHubGhostButton>
              </div>
              <p role="status" className={dateNote ? `mt-2 text-sm ${dateNote.refused ? "text-danger" : "text-foreground"}` : "sr-only"}>
                {dateNote && <span key={dateNote.count}>{dateNote.text}</span>}
              </p>
              <p className="mt-2 text-xs text-foreground-muted leading-relaxed">
                The first session stays on the event start date. A change to the frequency, number of sessions or start
                date removes your date changes.
              </p>
            </form>
          )}
        </div>
      </div>
    </>
  );
};
