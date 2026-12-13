package com.jclinical.automation.infra.adapters.out.persistence;

import com.jclinical.automation.domain.telegram.TelegramLinksPort;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Optional;
import java.util.UUID;

/** Guarda vínculos y canal preferido dentro del ámbito de cada clínica. */
public class JdbcTelegramLinks implements TelegramLinksPort {
    private final JdbcTemplate jdbc;
    public JdbcTelegramLinks(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @Override public Optional<String> phoneForChat(UUID clinic, long chat) {
        return jdbc.query("SELECT phone FROM automation.telegram_links WHERE clinic_id=? AND chat_id=?",
                (rs, n) -> rs.getString(1), clinic, chat).stream().findFirst();
    }
    @Override public void link(UUID clinic, long chat, String phone) {
        jdbc.update("INSERT INTO automation.telegram_links(clinic_id,chat_id,phone) VALUES(?,?,?) " +
                "ON CONFLICT (clinic_id,chat_id) DO UPDATE SET phone=EXCLUDED.phone, linked_at=now()", clinic, chat, phone);
    }
    @Override public void preferTelegram(UUID clinic, String phone) { setChannel(clinic, phone, "TELEGRAM"); }
    @Override public void preferWhatsApp(UUID clinic, String phone) { setChannel(clinic, phone, "WHATSAPP"); }
    private void setChannel(UUID clinic, String phone, String channel) {
        jdbc.update("INSERT INTO automation.contact_channels(clinic_id,phone,channel) VALUES(?,?,?) " +
                "ON CONFLICT (clinic_id,phone) DO UPDATE SET channel=EXCLUDED.channel,updated_at=now()", clinic, phone, channel);
    }
    @Override public Optional<String> preferredChannel(UUID clinic, String phone) {
        return jdbc.query("SELECT channel FROM automation.contact_channels WHERE clinic_id=? AND phone=?",
                (rs, n) -> rs.getString(1), clinic, phone).stream().findFirst();
    }
    @Override public Optional<Long> chatForPhone(UUID clinic, String phone) {
        return jdbc.query("SELECT chat_id FROM automation.telegram_links WHERE clinic_id=? AND phone=?",
                (rs, n) -> rs.getLong(1), clinic, phone).stream().findFirst();
    }
    @Override public void storeCallbackOption(UUID clinic, long chat, String callback, String option) {
        jdbc.update("INSERT INTO automation.telegram_callback_options(clinic_id,chat_id,callback_data,option_id) VALUES(?,?,?,?) " +
                "ON CONFLICT (clinic_id,chat_id,callback_data) DO UPDATE SET option_id=EXCLUDED.option_id,created_at=now()",
                clinic, chat, callback, option);
    }
    @Override public Optional<String> optionForCallback(UUID clinic, long chat, String callback) {
        return jdbc.query("SELECT option_id FROM automation.telegram_callback_options WHERE clinic_id=? AND chat_id=? AND callback_data=?",
                (rs, n) -> rs.getString(1), clinic, chat, callback).stream().findFirst();
    }
}
