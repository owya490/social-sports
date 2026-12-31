"use client";

import { ReservedSlot } from "@/interfaces/RecurringEventTypes";
import { validateEmail, EMAIL_VALIDATION_ERROR_MESSAGE } from "@/utilities/emailValidationUtils";
import { TrashIcon, PlusIcon, UserGroupIcon } from "@heroicons/react/24/outline";
import { Input } from "@material-tailwind/react";
import { useState, useEffect } from "react";

interface ReservedSlotsFormProps {
  reservedSlots: ReservedSlot[];
  setReservedSlots: (slots: ReservedSlot[]) => void;
  maxCapacity?: number;
}

// Separate component to manage local string state for number input
interface EditableSlotInputProps {
  value: number;
  onChange: (value: number) => void;
  min?: number;
  max?: number;
  size?: "md" | "lg";
  ariaLabel: string;
}

const EditableSlotInput = ({ value, onChange, min = 1, max, size = "md", ariaLabel }: EditableSlotInputProps) => {
  const [localValue, setLocalValue] = useState(String(value));

  // Sync local state when prop value changes (e.g., from parent update)
  useEffect(() => {
    setLocalValue(String(value));
  }, [value]);

  const handleBlur = () => {
    const parsed = Number(localValue);
    if (!Number.isSafeInteger(parsed) || parsed < min) {
      setLocalValue(String(value));
    } else {
      const next = max !== undefined && parsed > max ? max : parsed;
      setLocalValue(String(next));
      if (next !== value) onChange(next);
    }
  };

  return (
    <Input
      crossOrigin={undefined}
      type="number"
      aria-label={ariaLabel}
      value={localValue}
      onChange={(e) => setLocalValue(e.target.value)}
      onBlur={handleBlur}
      min={min}
      max={max}
      size={size}
      className="rounded-md focus:ring-0"
    />
  );
};

export const ReservedSlotsForm = ({
  reservedSlots,
  setReservedSlots,
  maxCapacity,
}: ReservedSlotsFormProps) => {
  const [newEmail, setNewEmail] = useState("");
  const [newName, setNewName] = useState("");
  const [newSlots, setNewSlots] = useState<string>("1");
  const [emailError, setEmailError] = useState<string | null>(null);
  const [nameError, setNameError] = useState<string | null>(null);

  const slotsValue = Number(newSlots);
  const invalidSlots = !Number.isSafeInteger(slotsValue) || slotsValue < 1;
  const totalReservedSlots = reservedSlots.reduce((sum, slot) => sum + slot.slots, 0);

  const handleAddSlot = () => {
    setEmailError(null);
    setNameError(null);

    const trimmedEmail = newEmail.trim().toLowerCase();
    const trimmedName = newName.trim();

    if (!trimmedEmail) {
      setEmailError("Email is required");
      return;
    }

    if (!validateEmail(trimmedEmail)) {
      setEmailError(EMAIL_VALIDATION_ERROR_MESSAGE);
      return;
    }

    if (!trimmedName) {
      setNameError("Name is required");
      return;
    }

    if (invalidSlots) return;

    // Check for duplicate email and name combination
    if (
      reservedSlots.some(
        (slot) =>
          slot.email.toLowerCase() === trimmedEmail &&
          slot.name.toLowerCase() === trimmedName.toLowerCase()
      )
    ) {
      setEmailError("This email and name combination already has reserved slots");
      return;
    }

    if (maxCapacity !== undefined && totalReservedSlots + slotsValue > maxCapacity) {
      setEmailError(
        maxCapacity === 0
          ? "Check the available tickets before you reserve spots."
          : `Cannot exceed event capacity (${maxCapacity} spots)`
      );
      return;
    }

    const newSlot: ReservedSlot = {
      email: trimmedEmail,
      name: trimmedName,
      slots: slotsValue,
    };

    setReservedSlots([...reservedSlots, newSlot]);
    setNewEmail("");
    setNewName("");
    setNewSlots("1");
  };

  const handleRemoveSlot = (emailToRemove: string, nameToRemove: string) => {
    setReservedSlots(
      reservedSlots.filter((slot) => !(slot.email === emailToRemove && slot.name === nameToRemove))
    );
  };

  const handleUpdateSlots = (email: string, name: string, slots: number) => {
    if (slots < 1) return;

    setReservedSlots(
      reservedSlots.map((slot) =>
        slot.email === email && slot.name === name ? { ...slot, slots } : slot
      )
    );
  };

  const slotLimit = (slots: number) =>
    maxCapacity === undefined ? undefined : slots + Math.max(0, maxCapacity - totalReservedSlots);

  const handleKeyPress = (e: React.KeyboardEvent) => {
    if (e.key === "Enter") {
      e.preventDefault();
      handleAddSlot();
    }
  };

  return (
    <div>
      <p className="text-sm mb-5">
        Reserve spots for specific people. Each new session books these spots for them, and they appear in its attendee
        list.
      </p>

      {/* Add new reserved slot */}
      <div className="grid grid-cols-1 md:grid-cols-[2fr_2fr_1fr_auto] gap-2 mb-4 items-end">
        <div>
          <Input
            label="Email Address"
            aria-label="Email Address"
            crossOrigin={undefined}
            value={newEmail}
            onChange={(e) => {
              setNewEmail(e.target.value);
              setEmailError(null);
            }}
            onKeyDown={handleKeyPress}
            error={!!emailError}
            className="rounded-md focus:ring-0"
            size="lg"
          />
        </div>
        <div>
          <Input
            label="Attendee Name"
            aria-label="Attendee Name"
            crossOrigin={undefined}
            value={newName}
            onChange={(e) => {
              setNewName(e.target.value);
              setNameError(null);
            }}
            onKeyDown={handleKeyPress}
            error={!!nameError}
            className="rounded-md focus:ring-0"
            size="lg"
          />
        </div>
        <div>
          <Input
            label="Slots"
            aria-label="Slots"
            crossOrigin={undefined}
            type="number"
            value={newSlots}
            onChange={(e) => setNewSlots(e.target.value)}
            error={invalidSlots}
            onKeyDown={handleKeyPress}
            min={1}
            className="rounded-md focus:ring-0"
            size="lg"
          />
        </div>
        <button
          type="button"
          onClick={handleAddSlot}
          className="flex items-center justify-center gap-1.5 bg-black text-white text-sm font-medium rounded-lg hover:bg-gray-800 transition-colors h-[42px] px-4"
        >
          <PlusIcon className="w-5 h-5" aria-hidden />
          Add
        </button>
      </div>

      {/* Error messages */}
      {emailError && <div className="text-red-600 text-sm mb-3">{emailError}</div>}
      {nameError && <div className="text-red-600 text-sm mb-3">{nameError}</div>}
      {invalidSlots && <div className="text-red-600 text-sm mb-3">Enter a whole number of slots greater than zero.</div>}

      {/* Reserved slots list */}
      {reservedSlots.length > 0 && (
        <div className="border border-blue-gray-200 rounded-lg overflow-hidden">
          {/* Desktop header - hidden on mobile */}
          <div className="hidden md:block bg-gray-50 px-4 py-2 border-b border-blue-gray-200">
            <div className="grid grid-cols-[2fr_2fr_1fr_auto] gap-2 text-sm font-medium text-gray-600">
              <span>Email</span>
              <span>Name</span>
              <span>Slots ({totalReservedSlots} total)</span>
              <span className="w-[42px]"></span>
            </div>
          </div>
          {/* Mobile header */}
          <div className="md:hidden bg-gray-50 px-4 py-2 border-b border-blue-gray-200">
            <span className="text-sm font-medium text-gray-600">
              Reserved Attendees ({totalReservedSlots} total slots)
            </span>
          </div>
          <div className="divide-y divide-blue-gray-200">
            {reservedSlots.map((slot) => (
              <div key={`${slot.email}-${slot.name}`}>
                {/* Desktop row */}
                <div className="hidden md:grid grid-cols-[2fr_2fr_1fr_auto] gap-2 items-center px-4 py-3 hover:bg-gray-50">
                  <span className="text-sm text-gray-800 truncate">{slot.email}</span>
                  <span className="text-sm text-gray-800 truncate">{slot.name}</span>
                  <div>
                    <EditableSlotInput
                      ariaLabel={`Slots for ${slot.name}`}
                      value={slot.slots}
                      onChange={(newValue) => handleUpdateSlots(slot.email, slot.name, newValue)}
                      min={1}
                      max={slotLimit(slot.slots)}
                      size="md"
                    />
                  </div>
                  <button
                    type="button"
                    onClick={() => handleRemoveSlot(slot.email, slot.name)}
                    aria-label={`Remove ${slot.name}`}
                    className="w-[42px] h-[42px] flex items-center justify-center text-red-500 hover:bg-red-50 rounded-lg transition-colors"
                  >
                    <TrashIcon className="w-5 h-5" />
                  </button>
                </div>
                {/* Mobile card */}
                <div className="md:hidden px-4 py-3 hover:bg-gray-50">
                  <div className="flex justify-between items-start mb-2">
                    <div className="flex-1 min-w-0 pr-2">
                      <p className="text-sm font-medium text-gray-800 truncate">{slot.name}</p>
                      <p className="text-xs text-gray-500 truncate">{slot.email}</p>
                    </div>
                    <button
                      type="button"
                      onClick={() => handleRemoveSlot(slot.email, slot.name)}
                      aria-label={`Remove ${slot.name}`}
                      className="p-1 text-red-500 hover:bg-red-50 rounded transition-colors flex-shrink-0"
                    >
                      <TrashIcon className="w-4 h-4" />
                    </button>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-gray-500">Slots:</span>
                    <div className="w-20">
                      <EditableSlotInput
                        ariaLabel={`Slots for ${slot.name}`}
                        value={slot.slots}
                        onChange={(newValue) => handleUpdateSlots(slot.email, slot.name, newValue)}
                        min={1}
                        max={slotLimit(slot.slots)}
                        size="md"
                      />
                    </div>
                  </div>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {reservedSlots.length === 0 && (
        <div className="text-center py-6 border border-dashed border-blue-gray-300 rounded-lg">
          <UserGroupIcon className="w-8 h-8 mx-auto text-gray-400 mb-2" />
          <p className="text-gray-500 text-sm">No reserved slots yet</p>
          <p className="text-gray-400 text-xs">Add attendees above to reserve spots</p>
        </div>
      )}
    </div>
  );
};
