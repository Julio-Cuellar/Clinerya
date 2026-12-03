// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Field } from "./Field";
import { ConfirmDiscardModal, ConfirmSaveChangesModal } from "./ConfirmDiscardModal";
import { ExportPdfModal } from "./ExportPdfModal";
import { FileFieldEditor } from "./FileFieldEditor";
import { TableFieldEditor } from "./TableFieldEditor";
import { attachmentsApi } from "@shared/api/api";

vi.mock("@shared/api/api", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@shared/api/api")>();
  return { ...actual, attachmentsApi: { upload: vi.fn(), remove: vi.fn(), downloadBlob: vi.fn() } };
});

describe("shared UI controls", () => {
  beforeEach(() => vi.clearAllMocks());
  afterEach(cleanup);

  it("renders required text inputs and selectable options", async () => {
    render(<><Field name="email" label="Correo" type="email" required placeholder="correo" />
      <Field name="role" label="Rol" options={[{ value: "admin", label: "Administración" }]} /></>);
    expect((screen.getByLabelText("Correo") as HTMLInputElement).required).toBe(true);
    await userEvent.selectOptions(screen.getByLabelText("Rol"), "admin");
    expect((screen.getByLabelText("Rol") as HTMLSelectElement).value).toBe("admin");
  });

  it("notifies save, discard and cancel decisions and disables save while saving", async () => {
    const onSaveRequest = vi.fn();
    const onDiscard = vi.fn();
    const onCancel = vi.fn();
    const { rerender, container } = render(<ConfirmDiscardModal saving onSaveRequest={onSaveRequest} onDiscard={onDiscard} onCancel={onCancel} />);
    expect((screen.getByRole("button", { name: "Guardar" }) as HTMLButtonElement).disabled).toBe(true);
    rerender(<ConfirmDiscardModal saving={false} onSaveRequest={onSaveRequest} onDiscard={onDiscard} onCancel={onCancel} />);
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));
    await userEvent.click(screen.getByRole("button", { name: "Descartar cambios" }));
    fireEvent.click(container.querySelector(".modal-overlay")!);
    expect(onSaveRequest).toHaveBeenCalledOnce();
    expect(onDiscard).toHaveBeenCalledOnce();
    expect(onCancel).toHaveBeenCalledOnce();
  });

  it("supports confirmation modal loading and cancel states", async () => {
    const onConfirm = vi.fn();
    const onCancel = vi.fn();
    const { rerender } = render(<ConfirmSaveChangesModal saving onConfirm={onConfirm} onCancel={onCancel} />);
    expect((screen.getByRole("button", { name: "Guardando..." }) as HTMLButtonElement).disabled).toBe(true);
    rerender(<ConfirmSaveChangesModal saving={false} onConfirm={onConfirm} onCancel={onCancel} />);
    await userEvent.click(screen.getByRole("button", { name: "Si, guardar cambios" }));
    await userEvent.click(screen.getByRole("button", { name: "Cancelar" }));
    expect(onConfirm).toHaveBeenCalledOnce();
    expect(onCancel).toHaveBeenCalledOnce();
  });

  it("exports all pages, current page and a normalized range", async () => {
    const onConfirm = vi.fn();
    const { rerender } = render(<ExportPdfModal totalPages={8} currentPage={3} onCancel={vi.fn()} onConfirm={onConfirm} />);
    await userEvent.click(screen.getByRole("button", { name: "Exportar" }));
    expect(onConfirm).toHaveBeenLastCalledWith({});
    await userEvent.click(screen.getByLabelText("Solo la página actual (3)"));
    await userEvent.click(screen.getByRole("button", { name: "Exportar" }));
    expect(onConfirm).toHaveBeenLastCalledWith({ from: 3, to: 3 });
    await userEvent.click(screen.getByLabelText("Rango de páginas"));
    fireEvent.change(screen.getByLabelText("De"), { target: { value: "7" } });
    fireEvent.change(screen.getByLabelText("A"), { target: { value: "2" } });
    await userEvent.click(screen.getByRole("button", { name: "Exportar" }));
    expect(onConfirm).toHaveBeenLastCalledWith({ from: 2, to: 7 });
    rerender(<ExportPdfModal totalPages={2} currentPage={1} onCancel={vi.fn()} onConfirm={onConfirm} />);
  });

  it("edits, adds and removes table rows while respecting read-only columns", async () => {
    const onChange = vi.fn();
    const { rerender, container } = render(<TableFieldEditor columns={["A", "B"]} value='[["uno","dos"]]' onChange={onChange} readOnlyColumns={[1]} />);
    const cells = container.querySelectorAll("tbody input");
    expect((cells[1] as HTMLInputElement).disabled).toBe(true);
    fireEvent.change(cells[0], { target: { value: "nuevo" } });
    expect(onChange).toHaveBeenLastCalledWith('[["nuevo","dos"]]');
    await userEvent.click(screen.getByRole("button", { name: "Agregar fila" }));
    expect(onChange).toHaveBeenLastCalledWith('[["uno","dos"],["",""]]');
    rerender(<TableFieldEditor columns={["A", "B"]} value='[["uno","dos"]]' onChange={onChange} />);
    await userEvent.click(screen.getByRole("button", { name: "Eliminar fila" }));
    expect(onChange).toHaveBeenLastCalledWith('[["",""]]');
    rerender(<TableFieldEditor columns={["A"]} value='[["x"]]' onChange={onChange} readOnly />);
    expect((screen.getByRole("textbox") as HTMLInputElement).disabled).toBe(true);
    expect(screen.queryByRole("button", { name: "Agregar fila" })).toBeNull();
  });

  it("uploads, views and removes attachments and displays friendly errors", async () => {
    const onChange = vi.fn();
    const attachment = { id: "file-1", originalFilename: "nota.pdf", contentType: "application/pdf", sizeBytes: 2048, createdAt: "2025-01-01T00:00:00Z" };
    vi.mocked(attachmentsApi.upload).mockResolvedValue(attachment);
    vi.mocked(attachmentsApi.remove).mockResolvedValue(undefined);
    vi.mocked(attachmentsApi.downloadBlob).mockResolvedValue(new Blob(["pdf"]));
    const open = vi.spyOn(window, "open").mockImplementation(() => null);
    URL.createObjectURL = vi.fn(() => "blob:test");
    const { container, rerender } = render(<FileFieldEditor patientId="p1" clinicId="c1" elementId="e1" value="[]" onChange={onChange} />);
    const file = new File(["pdf"], "nota.pdf", { type: "application/pdf" });
    fireEvent.change(container.querySelector('input[type="file"]')!, { target: { files: [file] } });
    await waitFor(() => expect(attachmentsApi.upload).toHaveBeenCalledWith("p1", "c1", "e1", file));
    expect(onChange).toHaveBeenCalledWith(JSON.stringify([attachment]));
    rerender(<FileFieldEditor patientId="p1" clinicId="c1" elementId="e1" value={JSON.stringify([attachment])} onChange={onChange} />);
    await userEvent.click(screen.getByRole("button", { name: "nota.pdf" }));
    await waitFor(() => expect(open).toHaveBeenCalledOnce());
    await userEvent.click(screen.getByRole("button", { name: "Eliminar archivo" }));
    expect(attachmentsApi.remove).toHaveBeenCalledWith("p1", "file-1");
    expect(onChange).toHaveBeenLastCalledWith("[]");
    vi.mocked(attachmentsApi.remove).mockRejectedValueOnce(new Error("network down"));
    await userEvent.click(screen.getByRole("button", { name: "Eliminar archivo" }));
    await waitFor(() => expect(screen.getByText("Ocurrió un error inesperado.")).toBeTruthy());
    open.mockRestore();
  });
});
