import { EventData } from "@/interfaces/EventTypes";
import { timestampToTimeOfDay, timestampToDateString } from "@/services/src/datetimeUtils";
import { Tab, TabGroup, TabList, TabPanel, TabPanels } from "@headlessui/react";
import Link from "next/link";
import { RichTextEditorContent } from "../editor/RichTextEditorContent";

const tabClass =
  "border-b-2 border-transparent pb-3 text-sm font-semibold text-foreground-secondary data-[selected]:border-foreground data-[selected]:text-foreground";

export default function EventDescription({ event }: { event: EventData }) {
  const { description, organiserId, registrationDeadline } = event;
  return (
    <TabGroup>
      <TabList className="flex gap-5 border-b border-border">
        <Tab className={tabClass}>About</Tab>
        <Tab className={tabClass}>Cancellations &amp; refunds</Tab>
      </TabList>
      <TabPanels className="mt-4 break-words leading-relaxed">
        <TabPanel>
          <RichTextEditorContent description={description} />
          {!event.paused && (
            <p className="mt-4 text-sm text-foreground-secondary">
              Registration deadline · {timestampToDateString(registrationDeadline)},{" "}
              {timestampToTimeOfDay(registrationDeadline)}
            </p>
          )}
        </TabPanel>
        <TabPanel className="space-y-3">
          <p>
            The organiser sets the cancellation and refund policy for this event. To cancel a booking or request a
            refund, contact the organiser directly.
          </p>
          <p>Platform and payment processing fees are non-refundable unless the law requires a refund.</p>
          <div className="flex flex-wrap gap-x-5 gap-y-2 text-sm font-semibold underline underline-offset-4">
            <Link href={`/user/${organiserId}`}>Contact the organiser</Link>
            <Link href="/terms-data-policy">SPORTSHUB terms</Link>
          </div>
        </TabPanel>
      </TabPanels>
    </TabGroup>
  );
}
