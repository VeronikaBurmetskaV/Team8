import { describe, expect, it } from "vitest";
import { renderToString } from "react-dom/server";
import { feedTexts } from "../../shared/messages.uk";
import { BrandOnlyPlaque, brandFeedOf } from "./FeedPage";

describe("/feed?brand=<key>", () => {
  it("the plaque «Бренд: ANDRE TAN ×» with a button that removes the filter", () => {
    const html = renderToString(
      <BrandOnlyPlaque name="ANDRE TAN" onRemove={() => {}} />,
    );
    expect(html).toContain("Бренд: ANDRE TAN");
    expect(html).toContain(
      'aria-label="Прибрати фільтр «ANDRE TAN» і свайпати все"',
    );
    expect(brandFeedOf(["andre tan"])).toBe("andre tan");
    expect(brandFeedOf([])).toBeNull();
    expect(brandFeedOf(["a", "b"])).toBeNull();
  });

  it("the end of a brand's cards", () => {
    expect(feedTexts.brandViewed("ANDRE TAN")).toBe(
      "Ви переглянули всі товари ANDRE TAN",
    );
    expect(feedTexts.swipeAll).toBe("Свайпати все");
    expect(feedTexts.toHome).toBe("На головну");
  });
});
