import { PRIVACY_PATH, TERMS_PATH } from "../content";

/** Enlaces legales para acceso y registro. Abren otra pestaña para no perder lo escrito en el formulario. */
export function LegalLinks({ acceptAction }: { acceptAction?: string }) {
  const terms = <a href={TERMS_PATH} target="_blank" rel="noopener">Términos y condiciones</a>;
  const privacy = <a href={PRIVACY_PATH} target="_blank" rel="noopener">Política de privacidad</a>;
  if (!acceptAction) return <p className="legal-links">{terms} · {privacy}</p>;
  return (
    <p className="legal-links">
      Al {acceptAction} aceptas los {terms} y confirmas que leíste la {privacy}. Este despliegue es una prueba: los
      datos se eliminarán al terminar las pruebas y la evaluación del jurado.
    </p>
  );
}
