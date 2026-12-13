import type { ChatChannel } from "../types";

export function ChatChannelBadge({ channel }: { channel?: ChatChannel }) {
  if (!channel) return null;
  return <span className="wa-pill info">{channel === "TELEGRAM" ? "Telegram" : "WhatsApp"}</span>;
}
