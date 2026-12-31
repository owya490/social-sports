import { URL } from "@/interfaces/Types";
import Image from "@/components/elements/AppImage";

interface EventImageProps {
  imageSrc: URL;
}

export default function EventImage(props: EventImageProps) {
  return (
    <Image
      priority
      fetchPriority="high"
      rel="preload"
      loading="eager"
      src={props.imageSrc}
      alt="Event Image"
      width={0}
      height={0}
      sizes="(max-width: 767px) 100vw, (max-width: 1199px) 55vw, 640px"
      className="object-cover h-auto w-full aspect-video"
    />
  );
}
