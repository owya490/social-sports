"use client";

import { MagnifyingGlassIcon } from "@heroicons/react/24/outline";
import { Select } from "@headlessui/react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { SearchType } from "../../interfaces/EventTypes";

export default function SearchBar() {
  const [searchParameter, setSearchParameter] = useState("");
  const [location, setLocation] = useState("");
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const router = useRouter();
  const [searchTypeSelected, setSearchTypeSelected] = useState<SearchType>(SearchType.EVENT);

  useEffect(() => {
    // Function to update state based on URL query parameters
    const updateStateFromQuery = () => {
      if (typeof window === "undefined") {
        // Return some default or empty values when not in a browser environment
        setSearchParameter("");
        setLocation("");
      }
      const searchParams = new URLSearchParams(window.location.search);
      const user = searchParams.get("user");
      const event = searchParams.get("event");
      const location = searchParams.get("location");
      if (user !== null) {
        setSearchParameter(user);
        setSearchTypeSelected(SearchType.USER);
      }
      if (event !== null) {
        setSearchParameter(event);
      }
      if (location !== null) {
        setLocation(location);
      }
    };
    updateStateFromQuery();
  }, [pathname, searchParams]);

  const handleSearchClick = () => {
    // Default to events
    let searchUrl = `/?event=${encodeURIComponent(searchParameter)}&location=${encodeURIComponent(location)}`;
    if (searchTypeSelected == SearchType.USER) {
      searchUrl = `/?user=${encodeURIComponent(searchParameter)}`;
    }
    router.push(searchUrl);
  };
  const handleKeyPress = (e: { key: string }) => {
    if (e.key === "Enter") {
      let searchUrl = `/?event=${encodeURIComponent(searchParameter)}&location=${encodeURIComponent(location)}`;
      if (searchTypeSelected == SearchType.USER) {
        searchUrl = `/?user=${encodeURIComponent(searchParameter)}`;
      }
      router.push(searchUrl);
    }
  };

  const [isFocused, setIsFocused] = useState(false);
  const groupRef = useRef(null);
  const selectRef = useRef(null);

  const [selectTargetWidth, setSelectTargetWidth] = useState(0);

  useEffect(() => {
    if (selectRef.current && isFocused) {
      // @ts-ignore
      const width = selectRef.current.getBoundingClientRect().width;
      setSelectTargetWidth(width);
    } else if (!isFocused) {
      setSelectTargetWidth(0);
    }
  }, [isFocused]);

  const handleFocus = () => {
    setIsFocused(true);
  };

  const handleBlur = (e: any) => {
    // Check if the newly focused element is still inside the group
    // @ts-ignore
    if (groupRef.current && !groupRef.current.contains(e.relatedTarget)) {
      setIsFocused(false);
    }
  };

  return (
    <div
      className="flex h-10 w-fit items-center rounded-full bg-surface pl-4 pr-1 text-sm transition-colors hover:bg-surface-hover focus-within:ring-1 focus-within:ring-border"
      ref={groupRef}
      onFocus={handleFocus}
      onBlur={handleBlur}
    >
      <input
        className="h-9 w-64 border-0 bg-transparent focus:ring-0"
        type="text"
        placeholder={`Search for ${
          SearchType[searchTypeSelected].charAt(0).toUpperCase() +
          SearchType[searchTypeSelected].toString().toLowerCase().slice(1)
        }s`}
        aria-label="Search for sports events"
        value={searchParameter}
        onChange={(e) => setSearchParameter(e.target.value)}
        onKeyDown={handleKeyPress}
      />
      {/* <div className="h-full bg-black w-[1px] mx-2"></div> */}
      {/* <input
        className="h-9 max-w-[160px] xl:max-w-[220px] border-0 focus:ring-0"
        type="text"
        placeholder="Sydney, AU"
        value={location}
        onChange={(e) => setLocation(e.target.value)}
        onKeyDown={handleKeyPress}
      /> */}
      <div
        className={`overflow-hidden transition-all duration-[400ms] mr-1 `}
        style={{ width: `${selectTargetWidth}px` }}
      >
        <Select
          ref={selectRef}
          className={`rounded-full bg-transparent border-0 py-1 px-1 pl-3 w-[5.65rem] hover:bg-core-hover focus:ring-0`}
          onChange={(e: any) => {
            setSearchTypeSelected(e.target.value);
          }}
          value={searchTypeSelected}
        >
          <option value={SearchType.EVENT}>Events</option>
          <option value={SearchType.USER}>Users</option>
        </Select>
      </div>
      <button
        onClick={handleSearchClick}
        className={`w-fit rounded-full items-center px-2 transition-all duration-[400ms] text-foreground flex ${
          isFocused ? "h-8" : "h-7"
        }`}
        aria-label="Search events"
      >
        <div className={`font-medium overflow-hidden transition-all ${isFocused ? "w-16" : "w-0"}`}>
          <p className="pt-[2.5px] pl-2">Search</p>
        </div>
        <MagnifyingGlassIcon className="h-5 w-5" />
      </button>
    </div>
  );
}
