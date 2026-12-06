// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ModuleWelcomeScreen } from "./ModuleWelcomeScreen";

describe("ModuleWelcomeScreen", () => {
  afterEach(cleanup);

  it("shows module-specific onboarding content and calls the primary action", async () => {
    const onStart = vi.fn();
    const { container } = render(<ModuleWelcomeScreen moduleKey="agenda" onStart={onStart} />);

    expect(screen.getByRole("heading", { name: "Prepara la operacion diaria de tu clinica" })).toBeTruthy();
    expect(screen.getByRole("region", { name: "Prepara la operacion diaria de tu clinica" })).toBeTruthy();
    expect(container.querySelector(".module-welcome-compact")).toBeNull();
    await userEvent.click(screen.getByRole("button", { name: /Comenzar en Agenda/ }));
    expect(onStart).toHaveBeenCalledOnce();
  });

  it("adds compact styling when requested", () => {
    const { container } = render(<ModuleWelcomeScreen moduleKey="pacientes" onStart={vi.fn()} compact />);

    expect(container.querySelector(".module-welcome-compact")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Construye el directorio clinico desde el primer registro" })).toBeTruthy();
  });
});
