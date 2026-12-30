"use client";

import { CreateEventWorkbench } from "@/components/events/create/CreateEventWorkbench";
import {
  createEventInitialData,
  CreateEventFormData,
} from "@/components/events/create/createEventFormTypes";
import Loading from "@/components/loading/Loading";
import { useUser } from "@/components/utility/UserContext";
import { EmptyEventData, EventId, NewEventData } from "@/interfaces/EventTypes";
import { EventTicketTypeId } from "@/interfaces/EventTicketTypeTypes";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { RecurrenceSchedule, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import { UserData } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { createEvent } from "@/services/src/events/eventsService";
import { bustOrganiserEventsCache } from "@/services/src/organiser/organiserEventsService";
import { buildNewEventInventory, createEventTicketTypeId } from "@/services/src/events/eventsUtils/eventTicketTypesUtils";
import { clampMaxTicketsPerTransaction } from "@/services/src/events/eventsUtils/ticketLimits";
import {
  getImageAndThumbnailUrlsWithDefaults,
  getUsersEventImagesUrls,
  getUsersEventThumbnailsUrls,
} from "@/services/src/images/imageService";
import { sendEmailOnCreateEventV2 } from "@/services/src/loops/loopsService";
import { createRecurrenceTemplate } from "@/services/src/recurringEvents/recurringEventsService";
import { dateAndTimeInLocalToTimestamp } from "@/services/src/datetimeUtils";
import { withInactiveStripePaymentDefaults } from "@/services/src/stripe/stripeUtils";
import { Timestamp } from "firebase/firestore";
import { useRouter } from "next/navigation";
import { FormEvent, useEffect, useRef, useState } from "react";

const createEventLogger = new Logger("CreateEvent");

/** @deprecated Use CreateEventFormData from createEventFormTypes */
export type FormData = CreateEventFormData;

export default function CreateEvent() {
  const { user } = useUser();
  const router = useRouter();
  const showForm = user.userId !== "";

  const [loading, setLoading] = useState(false);
  const [hasError, setHasError] = useState(false);
  const [hasAlert, setHasAlert] = useState(false);
  const [AlertMessage, setAlertMessage] = useState("");

  const [data, setData] = useState(createEventInitialData);
  // The server compares the full create request, including the generated ticket ID.
  const seriesIds = useRef<{ id: RecurrenceTemplateId; ticketTypeId: EventTicketTypeId }>();

  const [eventThumbnailsUrls, setEventThumbnailUrls] = useState<string[]>([]);
  const [eventImageUrls, setEventImageUrls] = useState<string[]>([]);
  const eventFormData = withInactiveStripePaymentDefaults(data, user.stripeAccountActive);

  useEffect(() => {
    const fetchUserImages = async () => {
      setEventThumbnailUrls(await getUsersEventThumbnailsUrls(user.userId));
      setEventImageUrls(await getUsersEventImagesUrls(user.userId));
    };
    fetchUserImages();
  }, [user]);

  function updateFields(fields: Partial<CreateEventFormData>) {
    setData((prev) => {
      return { ...prev, ...fields };
    });
  }

  function onSubmitFailure(message: string) {
    setLoading(false);
    setHasError(true);
    setHasAlert(true);
    setAlertMessage(message);
    window.scrollTo({ top: 0, behavior: "smooth" });
  }

  function validateForm(): boolean {
    const form = document.querySelector("form") as HTMLFormElement | null;
    if (form && !form.reportValidity()) {
      return false;
    }
    if (data.location === "") {
      setHasError(true);
      setAlertMessage("Location is required.");
      setHasAlert(true);
      window.scrollTo({ top: 0, behavior: "smooth" });
      return false;
    }
    if (hasError) {
      setHasAlert(true);
      setAlertMessage(AlertMessage || "Please fix the highlighted fields.");
      window.scrollTo({ top: 0, behavior: "smooth" });
      return false;
    }
    return true;
  }

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (!validateForm()) {
      return;
    }

    try {
      if (eventFormData.newRecurrenceData.recurrenceEnabled) {
        await createSeriesWorkflow(eventFormData, user);
        return;
      }
      const eventId = await createEventWorkflow(eventFormData, user);
      if (eventId !== null) {
        router.push(`/organiser/v2/event/${eventId}`);
      }
      // null: workflow already alerted (stay on page) or redirected (loading cleared, no alert)
    } catch (err) {
      createEventLogger.error(`Error creating event: ${err}`);
      onSubmitFailure("Failed to create event. Please try again.");
    }
  }

  async function createSeriesWorkflow(formData: CreateEventFormData, user: UserData): Promise<void> {
    setLoading(true);
    const [imageUrl, thumbnailUrl] = getImageAndThumbnailUrlsWithDefaults({ ...formData });
    const { id, ticketTypeId } = (seriesIds.current ??= {
      id: crypto.randomUUID() as string as RecurrenceTemplateId,
      ticketTypeId: createEventTicketTypeId(),
    });
    const newEventData = convertFormDataToEventData(formData, user, imageUrl, thumbnailUrl, ticketTypeId);
    let schedule: RecurrenceSchedule;
    let warning: string | undefined;
    try {
      ({ schedule, warning } = await createRecurrenceTemplate(
        id,
        newEventData,
        formData.newRecurrenceData,
        formData.startTime
      ));
    } catch (error) {
      createEventLogger.error(`Error creating recurring event ${id}: ${error}`);
      onSubmitFailure(
        error instanceof ConflictError
          ? `Your latest changes were not saved. ${error.message}`
          : "Could not confirm creation. Check your recurring events or try again on this page."
      );
      return;
    }
    bustOrganiserEventsCache();
    // The first session is not created yet when its create date is still ahead.
    const [firstDate] = Object.keys(schedule.dates).sort();
    const firstEventId = schedule.dates[firstDate]?.eventId;
    if (firstEventId) {
      try {
        await sendEmailOnCreateEventV2(firstEventId, newEventData.isPrivate ? "Private" : "Public");
      } catch (error) {
        createEventLogger.error(`Create email failed for event ${firstEventId}: ${error}`);
      }
    }
    if (warning === "SERIES_HELD") {
      window.alert("The series was saved, but new sessions cannot open for it. Contact support.");
    } else if (warning) {
      window.alert("The series was saved, but some sessions may not have opened. Check today's sessions now.");
    }
    router.push(`/organiser/v2/event/recurring-events/${id}`);
  }

  async function createEventWorkflow(formData: CreateEventFormData, user: UserData): Promise<EventId | null> {
    setLoading(true);
    const [imageUrl, thumbnailUrl] = getImageAndThumbnailUrlsWithDefaults({ ...formData });

    const newEventData = convertFormDataToEventData(formData, user, imageUrl, thumbnailUrl);
    let newEventId: EventId | null = null;
    try {
      newEventId = await createEvent(newEventData);
      if (newEventId === null) {
        onSubmitFailure("Failed to create event. Please try again.");
        return null;
      }
      bustOrganiserEventsCache();
      await sendEmailOnCreateEventV2(newEventId, newEventData.isPrivate ? "Private" : "Public");
    } catch (error) {
      if (error === "Rate Limited") {
        setLoading(false);
        router.push("/error/CREATE_UPDATE_EVENT_RATELIMITED");
        return null;
      } else if (error == "Sendgrid failed") {
        return newEventId;
      } else {
        setLoading(false);
        router.push("/error");
        return null;
      }
    }
    return newEventId;
  }

  function convertFormDataToEventData(
    formData: CreateEventFormData,
    user: UserData,
    imageUrl: string,
    thumbnailUrl: string,
    ticketTypeId?: EventTicketTypeId
  ): NewEventData {
    const paymentFields = withInactiveStripePaymentDefaults(formData, user.stripeAccountActive);
    return {
      location: formData.location,
      name: formData.name,
      description: formData.description,
      image: imageUrl,
      thumbnail: thumbnailUrl,
      eventTags: formData.tags,
      isActive: true,
      isPrivate: formData.isPrivate,
      attendees: {},
      attendeesMetadata: {},
      accessCount: 0,
      organiserId: user.userId,
      registrationDeadline: convertDateAndTimeStringToTimestamp(
        formData.registrationEndDate,
        formData.registrationEndTime
      ),
      locationLatLng: {
        lat: formData.lat,
        lng: formData.lng,
      },
      sport: formData.sport,
      paymentsActive: paymentFields.paymentsActive,
      startDate: convertDateAndTimeStringToTimestamp(formData.startDate, formData.startTime),
      endDate: convertDateAndTimeStringToTimestamp(formData.endDate, formData.endTime),
      stripeFeeToCustomer: paymentFields.stripeFeeToCustomer,
      promotionalCodesEnabled: paymentFields.promotionalCodesEnabled,
      paused: formData.paused,
      eventLink: formData.eventLink,
      hideVacancy: formData.hideVacancy,
      waitlistEnabled: formData.waitlistEnabled,
      bookingApprovalEnabled: paymentFields.bookingApprovalEnabled,
      formId: formData.formId,
      showAttendeesOnEventPage: formData.showAttendeesOnEventPage,
      supportedPaymentProviders: [...EmptyEventData.supportedPaymentProviders],
      maxTicketsPerTransaction: clampMaxTicketsPerTransaction(
        formData.maxTicketsPerTransaction,
        formData.capacity
      ),
      ...buildNewEventInventory(formData.price, formData.capacity, null, ticketTypeId),
    };
  }

  function convertDateAndTimeStringToTimestamp(date: string, time: string): Timestamp {
    return dateAndTimeInLocalToTimestamp(date, time);
  }

  const handleAlertClose = () => {
    setHasError(false);
    setHasAlert(false);
    setAlertMessage("");
  };

  return loading ? (
    <Loading />
  ) : (
    <>
      {/*
        THESIS: Compact create — thumbnail rail beside essentials on the footer shell.
        OWN-WORLD: Honest Clubhouse on white canvas; Satoshi; dense soft controls.
        STORY: Organiser names the session, sets when/where/price, creates with bookings open by default.
        FIRST VIEWPORT: Thumbnail + sport + Public|Private left; title; when/where; side-by-side options; Create.
        FORM: Luma density inside organiser tokens; site footer layout; deep edits in EventHubPanel.
      */}
      {!showForm ? (
        <div className="h-screen w-full flex justify-center items-center bg-background text-foreground font-sans">
          Please Login/ Register to Access
        </div>
      ) : (
        <CreateEventWorkbench
          data={eventFormData}
          user={user}
          updateField={updateFields}
          eventThumbnailsUrls={eventThumbnailsUrls}
          eventImageUrls={eventImageUrls}
          setThumbnailUrls={setEventThumbnailUrls}
          setImageUrls={setEventImageUrls}
          setHasError={setHasError}
          hasAlert={hasAlert}
          alertMessage={AlertMessage}
          onAlertClose={handleAlertClose}
          onSubmit={submit}
        />
      )}
    </>
  );
}
