import { MagnifyingGlassIcon } from "@heroicons/react/24/outline";

interface MobileSearchBarProps {
  openSearchInput: () => void;
}

export default function MobileSearchBar(props: MobileSearchBarProps) {
  return (
    <button
      type="button"
      onClick={props.openSearchInput}
      aria-label="Open search"
      className="flex rounded-full h-10 pl-5 pr-0.5 items-center bg-surface w-full max-w-full min-w-0 cursor-pointer"
    >
      <span className="flex-1 text-gray-500 text-sm truncate text-left">Search events</span>
      <span className="w-7 h-7 rounded-full mr-2 flex-shrink-0 flex items-center justify-center">
        <MagnifyingGlassIcon className="h-5 w-5" />
      </span>
    </button>
  );
}
