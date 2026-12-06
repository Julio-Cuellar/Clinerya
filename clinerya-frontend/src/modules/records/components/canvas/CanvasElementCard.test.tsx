// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { CanvasElementCard } from "./CanvasElementCard";
import type { TemplateElement } from "@modules/records/types";

vi.mock("../OdontogramField", () => ({ OdontogramField: ({ value, onChange }: { value?: string; onChange: (value: string) => void }) => (
  <input aria-label="Odontograma de prueba" value={value ?? ""} onChange={(event) => onChange(event.target.value)} />
) }));

const element = (type: TemplateElement["type"] = "text", overrides: Partial<TemplateElement> = {}): TemplateElement => ({
  id: "field-1", label: "Campo", type, x: 10, y: 20, width: 220, height: 80, ...overrides
});
const renderCard = (item = element()) => {
  const onChange = vi.fn(); const onRemove = vi.fn(); const onPointerDownSelect = vi.fn(() => [item.id]);
  const onDragBy = vi.fn(); const onDragEnd = vi.fn();
  const view = render(<CanvasElementCard element={item} onChange={onChange} onRemove={onRemove}
    onPointerDownSelect={onPointerDownSelect} onDragBy={onDragBy} onDragEnd={onDragEnd}
    selected canvasWidth={900} canvasHeight={1000} />);
  return { ...view, onChange, onRemove, onPointerDownSelect, onDragBy, onDragEnd };
};
afterEach(cleanup);

describe("CanvasElementCard", () => {
  it("edits labels and select options, dispatches selection and removes the field", async () => {
    const user = userEvent.setup();
    const item = element("select", { options: ["Sí", "No"] });
    const { onChange, onRemove, onPointerDownSelect } = renderCard(item);
    fireEvent.change(screen.getByPlaceholderText("Etiqueta del campo"), { target: { value: "¿Fuma?" } });
    expect(onChange).toHaveBeenLastCalledWith({ ...item, label: "¿Fuma?" });
    await user.click(screen.getByRole("button", { name: "Sí, No" }));
    const options = screen.getByPlaceholderText("Opción 1, Opción 2, Opción 3");
    fireEvent.change(options, { target: { value: " A, B, , C " } });
    fireEvent.blur(options);
    expect(onChange).toHaveBeenLastCalledWith({ ...item, options: ["A", "B", "C"] });
    onPointerDownSelect.mockClear();
    fireEvent.pointerDown(screen.getByPlaceholderText("Etiqueta del campo"), { pointerId: 1, clientX: 0, clientY: 0 });
    expect(onPointerDownSelect).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("button", { name: "Eliminar elemento" }));
    expect(onRemove).toHaveBeenCalledOnce();
  });

  it("edits table columns and clamps drag and resize within the canvas", () => {
    const item = element("table", { columns: ["Inicio", "Fin"] });
    const { onChange, onDragBy, onDragEnd } = renderCard(item);
    fireEvent.click(screen.getByTitle("Editar columnas"));
    const columns = screen.getByPlaceholderText("Columna 1, Columna 2, Columna 3");
    fireEvent.change(columns, { target: { value: "A, B" } });
    fireEvent.blur(columns);
    expect(onChange).toHaveBeenCalledWith({ ...item, columns: ["A", "B"] });

    const card = document.querySelector(".canvas-element-card")!;
    fireEvent.pointerDown(card, { pointerId: 1, clientX: 5, clientY: 8 });
    fireEvent.pointerMove(card, { pointerId: 1, clientX: 25, clientY: 18 });
    fireEvent.pointerUp(card, { pointerId: 1 });
    expect(onDragBy).toHaveBeenCalledWith(["field-1"], 20, 10);
    expect(onDragEnd).toHaveBeenCalledOnce();

    const handle = document.querySelector(".canvas-element-resize-handle")!;
    fireEvent.pointerDown(handle, { pointerId: 1, clientX: 0, clientY: 0 });
    fireEvent.pointerMove(handle, { pointerId: 1, clientX: -500, clientY: -500 });
    expect(onChange).toHaveBeenLastCalledWith({ ...item, width: 140, height: 40 });
    fireEvent.pointerUp(handle, { pointerId: 1 });
  });

  it("renders file, clinic header and signature previews and keeps an odontogram preview local", async () => {
    const user = userEvent.setup();
    const { rerender } = renderCard(element("file"));
    expect(screen.getByText("Adjuntar archivo (PDF, JPG, PNG)")).toBeTruthy();
    rerender(<CanvasElementCard element={element("clinic_header")} onChange={vi.fn()} onRemove={vi.fn()} onPointerDownSelect={vi.fn(() => [])}
      onDragBy={vi.fn()} onDragEnd={vi.fn()} selected={false} canvasWidth={900} canvasHeight={1000} />);
    expect(screen.getByText("Logotipo y datos de la clínica (automático)")).toBeTruthy();
    rerender(<CanvasElementCard element={element("signature_patient")} onChange={vi.fn()} onRemove={vi.fn()} onPointerDownSelect={vi.fn(() => [])}
      onDragBy={vi.fn()} onDragEnd={vi.fn()} selected={false} canvasWidth={900} canvasHeight={1000} />);
    expect(screen.getByText("Firma del paciente")).toBeTruthy();
    rerender(<CanvasElementCard element={element("odontogram")} onChange={vi.fn()} onRemove={vi.fn()} onPointerDownSelect={vi.fn(() => [])}
      onDragBy={vi.fn()} onDragEnd={vi.fn()} selected={false} canvasWidth={900} canvasHeight={1000} />);
    await user.type(screen.getByLabelText("Odontograma de prueba"), "respuesta");
    expect((screen.getByLabelText("Odontograma de prueba") as HTMLInputElement).value).toBe("respuesta");
  });
});
