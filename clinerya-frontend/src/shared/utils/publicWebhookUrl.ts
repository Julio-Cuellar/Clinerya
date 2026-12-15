/** Construye URLs de webhook con el origen público configurado para este despliegue. */
export function publicWebhookUrl(path: string): string {
  const configuredOrigin = import.meta.env.VITE_PUBLIC_BASE_URL?.trim();
  const origin = configuredOrigin || window.location.origin;
  return new URL(path, `${origin.replace(/\/+$/, "")}/`).toString();
}
