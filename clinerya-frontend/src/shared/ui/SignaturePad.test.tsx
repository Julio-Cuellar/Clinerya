// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { getSignatureImageValue, SignaturePad } from "./SignaturePad";

beforeAll(() => {
  class TestPointerEvent extends MouseEvent {
    pointerId: number;
    constructor(type: string, init: MouseEventInit & { pointerId?: number } = {}) {
      super(type, init);
      this.pointerId = init.pointerId ?? 0;
    }
  }
  Object.defineProperty(window, "PointerEvent", { configurable: true, value: TestPointerEvent });
  Object.defineProperty(HTMLCanvasElement.prototype, "getContext", { configurable: true, value: vi.fn(() => null) });
});

describe("SignaturePad", () => {
  afterEach(cleanup);

  it("reads image data from legacy, serialized, malformed, and empty values", () => {
    const data = "data:image/png;base64,c2ln";
    expect(getSignatureImageValue(data)).toBe(data);
    expect(getSignatureImageValue(JSON.stringify({ version: 1, image: data, paths: [] }))).toBe(data);
    expect(getSignatureImageValue("not-json-signature")).toBe("not-json-signature");
    expect(getSignatureImageValue(undefined)).toBe("");
    expect(getSignatureImageValue(JSON.stringify({ image: 3, paths: [[{ x: 1, y: 1 }, null]] }))).toBe("");
  });

  it("draws pointer paths, ignores unrelated pointers and clears the signature", () => {
    const onChange = vi.fn();
    render(<SignaturePad label="Firma del paciente" signerName="Ana Pérez" value={undefined} onChange={onChange} storageKey="patient-signature-test" />);
    expect(screen.getByText("Ana Pérez")).toBeTruthy();
    const surface = document.querySelector(".signature-pad-canvas-wrap") as HTMLDivElement;
    vi.spyOn(surface, "getBoundingClientRect").mockReturnValue({
      x: 0, y: 0, left: 0, top: 0, right: 480, bottom: 180, width: 480, height: 180, toJSON: () => ({})
    });
    Object.defineProperty(surface, "setPointerCapture", { configurable: true, value: vi.fn() });
    Object.defineProperty(surface, "hasPointerCapture", { configurable: true, value: vi.fn(() => false) });

    fireEvent.pointerDown(surface, { pointerId: 7, clientX: 40, clientY: 50 });
    expect(onChange).toHaveBeenLastCalledWith(expect.stringContaining('"paths":[[{"x":40,"y":50}]]'));
    fireEvent.pointerMove(window, { pointerId: 8, clientX: 100, clientY: 100 });
    expect(surface.querySelectorAll("circle, polyline")).toHaveLength(1);
    fireEvent.pointerMove(window, { pointerId: 7, clientX: 120, clientY: 90 });
    expect(surface.querySelector("polyline")?.getAttribute("points")).toBe("40,50 120,90");

    fireEvent.pointerUp(window, { pointerId: 7, clientX: 120, clientY: 90 });
    const clearButton = screen.getByRole("button", { name: "Limpiar firma" });
    fireEvent.click(clearButton); // synthetic click after pointer release must not erase the drawing
    expect(clearButton.hasAttribute("disabled")).toBe(false);
    expect(onChange).not.toHaveBeenLastCalledWith("");
    fireEvent.click(clearButton);
    expect(onChange).toHaveBeenLastCalledWith("");
    expect(clearButton.hasAttribute("disabled")).toBe(true);
  });

  it("does not allow edits or clearing while disabled and reflects an existing signature", () => {
    const onChange = vi.fn();
    const image = "data:image/png;base64,existing";
    render(<SignaturePad label="Firma" value={image} onChange={onChange} storageKey="disabled-signature-test" disabled />);
    expect(document.querySelector(".signature-pad-image")?.getAttribute("src")).toBe(image);
    const surface = document.querySelector(".signature-pad-canvas-wrap") as HTMLDivElement;
    fireEvent.pointerDown(surface, { pointerId: 1, clientX: 10, clientY: 10 });
    fireEvent.click(screen.getByRole("button", { name: "Limpiar firma" }));
    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Limpiar firma" }).hasAttribute("disabled")).toBe(true);
  });
});
