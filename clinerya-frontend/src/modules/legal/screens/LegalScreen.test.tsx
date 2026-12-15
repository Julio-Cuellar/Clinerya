// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { LegalLinks } from "../components/LegalLinks";
import { LegalScreen } from "./LegalScreen";

describe("Legal documents", () => {
  afterEach(cleanup);

  it("states in the terms that this is a test deployment and its data will be deleted", () => {
    render(<LegalScreen document="terms" />);
    expect(screen.getByRole("heading", { level: 1, name: "Términos y condiciones" })).toBeTruthy();
    expect(screen.getByRole("heading", { name: "1. Despliegue de prueba y eliminación de datos" })).toBeTruthy();
    expect(screen.getByText(/los datos serán eliminados al terminar las pruebas y la evaluación del jurado/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "Política de privacidad" }).getAttribute("href")).toBe("/privacidad");
    expect(document.title).toBe("Términos y condiciones | Clinerya");
  });

  it("shows the privacy policy with the rights of the user and a link to the terms", () => {
    render(<LegalScreen document="privacy" />);
    expect(screen.getByRole("heading", { level: 1, name: "Política de privacidad" })).toBeTruthy();
    expect(screen.getByText(/derechos ARCO/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "Términos y condiciones" }).getAttribute("href")).toBe("/terminos");
  });

  it("opens the documents in another tab so the form is not lost", () => {
    render(<LegalLinks acceptAction="registrarte" />);
    for (const link of screen.getAllByRole("link")) expect(link.getAttribute("target")).toBe("_blank");
    expect(screen.getByText(/Al registrarte aceptas/)).toBeTruthy();
  });
});
