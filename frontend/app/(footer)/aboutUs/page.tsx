import type { Metadata } from "next";
import { AboutCard } from "@/components/AboutCard";
import AboutHero from "@/components/AboutHero";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "About Us | SPORTSHUB",
  description:
    "Learn about SPORTSHUB and our team. We build simple tools for players and social sports organisers.",
  path: "/aboutUs",
});

const AboutPage = () => {
  return (
    <div>
      <AboutHero />
      <AboutCard />
    </div>
  );
};

export default AboutPage;
