import { EventHubGhostButton, EventHubPrimaryButton } from "@/components/organiser/v2/event-hub/EventHubStage";
import { OrganiserModalDialog } from "@/components/organiser/v2/shared/OrganiserModalDialog";
import { RecurrenceDateKey } from "@/interfaces/RecurringEventTypes";

const DOUBLE_CLICK_MS = 500;

export type CreateSessionPrompt = {
  date: RecurrenceDateKey;
  /** The version of the series that the organiser read about. */
  version: number;
  when: string;
  notices: string[];
  openedAt: number;
};

type CreateSessionDialogProps = {
  open: boolean;
  /** Stays set while the dialog closes, so that its text does not disappear first. */
  prompt?: CreateSessionPrompt;
  onClose: () => void;
  onConfirm: () => void;
};

export function CreateSessionDialog({ open, prompt, onClose, onConfirm }: CreateSessionDialogProps) {
  // The second click of a double click on the row lands on this dialog, and could confirm it or close it.
  const unlessDoubleClick = (action: () => void) => () => {
    if (prompt && Date.now() - prompt.openedAt >= DOUBLE_CLICK_MS) action();
  };

  return (
    <OrganiserModalDialog open={open} onClose={unlessDoubleClick(onClose)} title="Create this session now?">
      <p className="mt-3 text-sm font-semibold text-foreground font-sans">{prompt?.when}</p>
      <ul className="mt-2 space-y-1 text-sm text-foreground-secondary font-sans">
        {prompt?.notices.map((notice) => <li key={notice}>{notice}</li>)}
      </ul>
      <p className="mt-3 text-sm text-foreground-secondary font-sans">
        If you delete this session later, you cannot add this date to this series again.
      </p>
      <div className="mt-5 flex justify-end gap-2">
        <EventHubGhostButton onClick={unlessDoubleClick(onClose)}>Cancel</EventHubGhostButton>
        <EventHubPrimaryButton onClick={unlessDoubleClick(onConfirm)}>Create session</EventHubPrimaryButton>
      </div>
    </OrganiserModalDialog>
  );
}
