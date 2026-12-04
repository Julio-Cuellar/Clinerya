// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ComplianceOverrideModal } from "./ComplianceOverrideModal";

describe("ComplianceOverrideModal", () => {
  afterEach(cleanup);

  it("shows known section names and only confirms the exact override phrase", async () => {
    const onConfirm = vi.fn();
    render(<ComplianceOverrideModal missingSections={["ficha_identificacion", "unknown-section"]} onCancel={vi.fn()} onConfirm={onConfirm} />);
    expect(screen.getByText("Ficha de identificación")).toBeTruthy();
    expect(screen.getByText("unknown-section")).toBeTruthy();
    const confirm = screen.getByRole("button", { name: "Guardar de todas formas" }) as HTMLButtonElement;
    expect(confirm.disabled).toBe(true);
    await userEvent.type(screen.getByPlaceholderText("Ignorar sugerencias"), "ignorar sugerencias");
    expect(confirm.disabled).toBe(true);
    await userEvent.clear(screen.getByPlaceholderText("Ignorar sugerencias"));
    await userEvent.type(screen.getByPlaceholderText("Ignorar sugerencias"), "Ignorar sugerencias");
    expect(confirm.disabled).toBe(false);
    await userEvent.click(confirm);
    expect(onConfirm).toHaveBeenCalledOnce();
  });

  it("cancels from the explicit action and overlay while keeping clicks inside the modal", () => {
    const onCancel = vi.fn();
    const { container } = render(<ComplianceOverrideModal missingSections={[]} onCancel={onCancel} onConfirm={vi.fn()} />);
    fireEvent.click(container.querySelector(".modal-card")!);
    expect(onCancel).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
    fireEvent.click(container.querySelector(".modal-overlay")!);
    expect(onCancel).toHaveBeenCalledTimes(2);
  });
});
