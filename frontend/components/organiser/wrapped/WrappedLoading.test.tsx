import { renderToStaticMarkup } from "react-dom/server";
import { WrappedLoading } from "./WrappedLoading";

describe("WrappedLoading", () => {
  it("renders the provided wrapped year", () => {
    const markup = renderToStaticMarkup(<WrappedLoading year={2026} />);

    expect(markup).toContain("SPORTSHUB WRAPPED 2026");
  });

  it("omits the year when none is provided", () => {
    const markup = renderToStaticMarkup(<WrappedLoading />);

    expect(markup).toContain("SPORTSHUB WRAPPED");
    expect(markup).not.toContain("SPORTSHUB WRAPPED 2025");
  });
});
