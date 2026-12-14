// @vitest-environment jsdom
import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { ChatChannelBadge } from "./ChatChannelBadge";

describe("ChatChannelBadge", () => {
  it("labels WhatsApp and Telegram chats and stays absent when no channel is supplied", () => {
    const { rerender } = render(<ChatChannelBadge channel="WHATSAPP" />);
    expect(screen.getByText("WhatsApp")).toBeTruthy();
    rerender(<ChatChannelBadge channel="TELEGRAM" />);
    expect(screen.getByText("Telegram")).toBeTruthy();
    rerender(<ChatChannelBadge />);
    expect(screen.queryByText("WhatsApp")).toBeNull();
    expect(screen.queryByText("Telegram")).toBeNull();
  });
});
