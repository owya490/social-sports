import { NO_SPORT_CHOSEN_STRING } from "@/services/src/filterService";
import Image from "@/components/elements/AppImage";
import { StaticImageData } from "next/image";

interface FilterIconProps {
  sportIdentifierString: string;
  name: string;
  image: StaticImageData;
  selectedSport: string;
  setSelectedSport: (sport: string) => void;
  applyFilters: (selectedSport: string) => Promise<void>;
}

export default function FilterIcon(props: FilterIconProps) {
  return (
    <button
      aria-pressed={props.selectedSport === props.sportIdentifierString}
      className="flex shrink-0 snap-start items-center gap-2 border-b-2 border-transparent py-3 text-sm font-medium text-foreground-secondary hover:text-foreground aria-pressed:border-foreground aria-pressed:text-foreground"
      onClick={() => {
        if (props.selectedSport === props.sportIdentifierString) {
          props.setSelectedSport(NO_SPORT_CHOSEN_STRING);
          props.applyFilters(NO_SPORT_CHOSEN_STRING);
        } else {
          props.setSelectedSport(props.sportIdentifierString);
          props.applyFilters(props.sportIdentifierString);
        }
      }}
    >
      <Image src={props.image} width={18} height={18} alt="" />
      {props.name}
    </button>
  );
}
