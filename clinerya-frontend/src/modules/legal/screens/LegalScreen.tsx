import { useEffect } from "react";
import { PRIVACY_PATH, TERMS_PATH, privacyDocument, termsDocument } from "../content";

/** Página pública de los documentos legales; se puede leer con o sin sesión. */
export function LegalScreen({ document: kind }: { document: "terms" | "privacy" }) {
  const content = kind === "terms" ? termsDocument : privacyDocument;
  const other =
    kind === "terms"
      ? { href: PRIVACY_PATH, label: privacyDocument.title }
      : { href: TERMS_PATH, label: termsDocument.title };

  useEffect(() => {
    const previous = document.title;
    document.title = `${content.title} | Clinerya`;
    return () => {
      document.title = previous;
    };
  }, [content.title]);

  return (
    <main className="legal-page">
      <a className="brand-row legal-brand" href="/">
        <span className="brand-dot" />
        <span className="brand-word">Clinerya</span>
      </a>
      <article className="panel legal-document">
        <header>
          <h1>{content.title}</h1>
          <p className="legal-date">Última actualización: {content.updatedAt}</p>
        </header>
        <p className="legal-highlight" role="note">{content.highlight}</p>
        <p>{content.intro}</p>
        {content.sections.map((section) => (
          <section key={section.title}>
            <h2>{section.title}</h2>
            {section.paragraphs?.map((paragraph) => <p key={paragraph}>{paragraph}</p>)}
            {section.items && (
              <ul>
                {section.items.map((item) => <li key={item}>{item}</li>)}
              </ul>
            )}
          </section>
        ))}
      </article>
      <nav className="legal-nav" aria-label="Documentos legales">
        <a href={other.href}>{other.label}</a>
        <a href="/">Ir a Clinerya</a>
      </nav>
    </main>
  );
}
