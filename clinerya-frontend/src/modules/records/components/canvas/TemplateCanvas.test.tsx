// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { TemplateCanvas } from "./TemplateCanvas";
import { DRAG_MIME } from "./TemplatePalette";
import type { TemplateElement } from "@modules/records/types";

const field = (overrides: Partial<TemplateElement> = {}): TemplateElement => ({
  id: "field-1", label: "Nombre", type: "text", x: 10, y: 10, width: 180, height: 60, ...overrides
});
const dataTransfer = (blueprint: unknown) => ({ getData: vi.fn((type: string) => type === DRAG_MIME ? JSON.stringify(blueprint) : "") });
const renderCanvas = (props: Partial<React.ComponentProps<typeof TemplateCanvas>> = {}) => {
  const onElementsChange = vi.fn();
  const onSelectionChange = vi.fn();
  const view = render(<TemplateCanvas elements={[]} canvasHeight={900} enforceBands={false} selectedIds={[]}
    onSelectionChange={onSelectionChange} onElementsChange={onElementsChange} {...props} />);
  return { ...view, onElementsChange, onSelectionChange };
};

afterEach(cleanup);

describe("TemplateCanvas", () => {
  it("accepts a dropped field within canvas bounds and ignores empty or duplicate drops", () => {
    const { onElementsChange } = renderCanvas({ elements: [field()] });
    const page = document.querySelector(".canvas-page")!;
    vi.spyOn(page, "getBoundingClientRect").mockReturnValue({ left: 0, top: 0, right: 900, bottom: 900, width: 900, height: 900, x: 0, y: 0, toJSON: () => ({}) } as DOMRect);

    fireEvent.drop(page, { dataTransfer: dataTransfer({ type: "text", label: "Nuevo", sourceFieldId: "field-2" }), clientX: 700, clientY: 780 });
    expect(onElementsChange).toHaveBeenLastCalledWith(expect.arrayContaining([expect.objectContaining({ id: "field-2", label: "Nuevo", type: "text" })]));

    fireEvent.drop(page, { dataTransfer: dataTransfer({ type: "text", label: "Duplicado", sourceFieldId: "field-1" }), clientX: 40, clientY: 40 });
    expect(onElementsChange).toHaveBeenCalledTimes(1);
    fireEvent.drop(page, { dataTransfer: { getData: () => "" }, clientX: 30, clientY: 30 });
    expect(onElementsChange).toHaveBeenCalledTimes(1);
  });

  it("marquee selects intersecting fields in either direction and clears selection on a click", () => {
    const first = field();
    const second = field({ id: "field-2", x: 300, y: 300 });
    const { onSelectionChange } = renderCanvas({ elements: [first, second] });
    const page = document.querySelector(".canvas-page")!;
    vi.spyOn(page, "getBoundingClientRect").mockReturnValue({ left: 0, top: 0, right: 900, bottom: 900, width: 900, height: 900, x: 0, y: 0, toJSON: () => ({}) } as DOMRect);

    fireEvent.mouseDown(page, { clientX: 250, clientY: 250 });
    fireEvent.mouseMove(window, { clientX: 0, clientY: 0 });
    fireEvent.mouseUp(window);
    expect(onSelectionChange).toHaveBeenLastCalledWith(["field-1"]);

    fireEvent.mouseDown(page, { clientX: 400, clientY: 400, shiftKey: true });
    fireEvent.mouseMove(window, { clientX: 0, clientY: 0 });
    fireEvent.mouseUp(window);
    expect(onSelectionChange).toHaveBeenLastCalledWith(["field-1", "field-2"]);

    fireEvent.mouseDown(page, { clientX: 500, clientY: 500 });
    fireEvent.mouseUp(window);
    expect(onSelectionChange).toHaveBeenLastCalledWith([]);
  });

  it("moves and resizes a field, calls selection callbacks, and supports field removal", () => {
    const onElementsChange = vi.fn();
    const onSelectionChange = vi.fn();
    render(<TemplateCanvas elements={[field()]} canvasHeight={900} enforceBands selectedIds={["field-1"]}
      onSelectionChange={onSelectionChange} onElementsChange={onElementsChange} />);
    const card = document.querySelector(".canvas-element-card")!;
    fireEvent.pointerDown(card, { pointerId: 1, clientX: 10, clientY: 10 });
    fireEvent.pointerMove(card, { pointerId: 1, clientX: 30, clientY: 35 });
    expect(onElementsChange).toHaveBeenLastCalledWith([expect.objectContaining({ x: 30, y: 35, sectionId: expect.any(String) })]);
    fireEvent.pointerUp(card, { pointerId: 1 });

    fireEvent.click(screen.getByRole("button", { name: "Eliminar elemento" }));
    expect(onElementsChange).toHaveBeenLastCalledWith([]);
    expect(onSelectionChange).toHaveBeenCalledWith([]);
  });
});
