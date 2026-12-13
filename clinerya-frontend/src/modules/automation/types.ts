/**
 * Contratos del modulo de automatizacion (asistente de WhatsApp). Las fechas llegan como LocalDateTime
 * del backend, sin zona: "2026-09-29T10:00:00", hora local de la clinica.
 */

export type PromptMode = "DEFAULT" | "CUSTOM";

export type AgentProvider = "GEMINI" | "DEEPSEEK" | "OPENROUTER";

export interface AgentModelOption { id: string; displayName: string; }

export interface AgentSettings {
  provider: AgentProvider;
  displayName: string;
  defaultModel: string;
  models: AgentModelOption[];
  hasApiKey: boolean;
  apiKeyHint: string | null;
  model: string | null;
  modelListed: boolean;
  verifiedAt: string | null;
  requiresDataNotice: boolean;
  dataNoticeAcceptedAt: string | null;
}

export interface ChannelSettingsView {
  whatsappPhoneNumberId: string | null;
  whatsappBusinessAccountId: string | null;
  accessTokenHint: string | null;
  appSecretHint: string | null;
  activeAgent: AgentProvider | null;
  agents: AgentSettings[];
  promptMode: PromptMode;
  customPrompt: string | null;
  defaultPrompt: string;
  webhookPath: string;
  /** Solo llega a quien administra integraciones. */
  verifyToken: string | null;
  chatRetentionMonths: number;
  enabled: boolean;
  whatsappVerifiedAt: string | null;
  missingToEnable: string[];
  patientTemplateName: string | null;
  doctorTemplateName: string | null;
  templateLanguage: string;
}

export type SecretKind = "WHATSAPP_ACCESS_TOKEN" | "WHATSAPP_APP_SECRET" | "GEMINI_API_KEY" | "DEEPSEEK_API_KEY" | "OPENROUTER_API_KEY";

export interface ConnectionTestResult {
  whatsappTested: boolean;
  whatsappOk: boolean;
  whatsappDetail: string;
  agentProvider: AgentProvider;
  agentOk: boolean;
  agentDetail: string;
}

export interface TelegramSettingsView {
  configured: boolean;
  botTokenHint: string | null;
  botUsername: string | null;
  webhookPath: string | null;
  webhookRegistered: boolean;
  verifiedAt: string | null;
  webhookVerifiedAt: string | null;
}

export interface TelegramConnectionTestResult { ok: boolean; detail: string; }
export type ChatChannel = "WHATSAPP" | "TELEGRAM";

export interface DoctorChannelView {
  staffId: string;
  phone: string | null;
  active: boolean;
  consentAt: string | null;
  updatedAt: string | null;
}

export interface DoctorChannelUpdate {
  phone: string;
  consent: boolean;
  active: boolean;
}

export interface Slot {
  start: string;
  end: string;
}

export interface AppointmentRequestView {
  id: string;
  patientId: string;
  patientName: string | null;
  doctorStaffId: string;
  doctorName: string | null;
  start: string;
  end: string;
  status: string;
  createdAt: string;
  expiresAt: string;
  appointmentId: string | null;
  rejectionReason: string | null;
  proposedOptions: Slot[];
}

export interface ChatSummary {
  phone: string;
  patientNames: string[];
  lastMessageAt: string;
  messageCount: number;
  /** Lo atiende una persona de la clinica (el agente calla). */
  humanAttention?: boolean;
  /** Quien lo tomo; null: lo pidio el agente. */
  attentionUserId?: string | null;
  attentionSince?: string | null;
  /** Nombre que el contacto puso en su perfil de WhatsApp. */
  profileName?: string | null;
  channel?: ChatChannel;
}

export type ContactSignal = "FOREIGN_NUMBER" | "FIRST_MESSAGE_HAS_LINK" | "NEVER_HAD_APPOINTMENT";

/** Paciente registrado con el celular del chat: solo identificacion y citas. */
export interface ContactPatient {
  patientId: string;
  fullName: string;
  age: number | null;
  registeredAt: string | null;
  whatsappConsent: boolean;
  nextStart: string | null;
  nextDoctorName: string | null;
  lastAttendedStart: string | null;
  lastAttendedDoctorName: string | null;
  attended: number;
  cancelled: number;
  noShows: number;
}

/** Ficha breve de quien escribe, para reconocerlo o sospechar de spam. */
export interface ChatContact {
  phone: string;
  profileName: string | null;
  firstMessageAt: string | null;
  messageCount: number;
  patients: ContactPatient[];
  signals: ContactSignal[];
}

/** Quien atiende un chat y hasta cuando WhatsApp permite escribirle texto libre. */
export interface ChatAttention {
  human: boolean;
  since: string | null;
  byUserId: string | null;
  replyUntil: string | null;
}

/** Un chat en pantalla: lo que manda el backend mas si tuvo actividad desde que se vio. */
export interface ChatListItem extends ChatSummary {
  unread: boolean;
}

export interface ChatMessage {
  id: string;
  phone: string;
  direction: "INBOUND" | "OUTBOUND" | "STAFF";
  text: string;
  optionLabels: string[];
  at: string;
  /** Quien del personal lo escribio (solo STAFF). */
  authorUserId?: string | null;
}

export interface ChatAccess {
  id: string;
  phone: string;
  userId: string;
  accessedAt: string;
}

/** Aviso en tiempo real de actividad en un chat: nunca trae el texto. */
export interface ChatActivityPush {
  phone: string;
  at: string;
}

export interface InboxChangePush {
  requestId: string;
  kind: "NEW";
}

export interface DoctorLeadTime {
  doctorStaffId: string;
  doctorName: string;
  minLeadMinutes: number;
}

export interface OnlineBookingSettings {
  slotMinutes: number;
  doctors: DoctorLeadTime[];
}
