import { useEffect, useState } from "react";
import { AppShell } from "@app/AppShell";
import { AuthScreen } from "@modules/auth/screens/AuthScreen";
import { markClinicSetupPending } from "@modules/clinics/lib/pendingClinicSetup";
import { claimPendingPlan, parsePlanParam, rememberPendingPlan } from "@modules/billing/pendingPlan";
import { ConfirmStaffScreen } from "@modules/auth/screens/ConfirmStaffScreen";
import { PasswordResetScreen } from "@modules/auth/screens/PasswordResetScreen";
import { AcceptSharingScreen } from "@modules/collaboration/screens/AcceptSharingScreen";
import { OnboardingGate } from "@modules/billing/screens/OnboardingGate";
import { PublicPlansScreen } from "@modules/billing/screens/PublicPlansScreen";
import { ShareViewScreen } from "@modules/collaboration/screens/ShareViewScreen";
import { LegalScreen } from "@modules/legal/screens/LegalScreen";
import { PRIVACY_PATH, TERMS_PATH } from "@modules/legal/content";
import { authApi, sessionStore } from "@shared/api/api";
import type { UserProfile } from "@modules/auth/types";
import type { Theme } from "@modules/settings/themeTypes";

export default function App() {
  const [user, setUser] = useState<UserProfile | null>(() => sessionStore.getUser());
  const [theme, setTheme] = useState<Theme>(() => (localStorage.getItem("medicloud.theme") as Theme) ?? "light");
  const [colorPalette, setColorPalette] = useState<string>(() => localStorage.getItem("medicloud.color-palette") ?? "default");

  const isConfirmStaff = window.location.pathname.startsWith("/confirm-staff");
  const isPasswordReset = window.location.pathname.startsWith("/reset-password");
  const isAcceptSharing = window.location.pathname.startsWith("/accept-sharing");
  const isShareView = window.location.pathname.startsWith("/share-view");
  const isPublicPlans = window.location.pathname.startsWith("/planes");
  const isTerms = window.location.pathname.startsWith(TERMS_PATH);
  const isPrivacy = window.location.pathname.startsWith(PRIVACY_PATH);

  useEffect(() => {
    if (user) {
      document.documentElement.dataset.theme = theme;
      localStorage.setItem("medicloud.theme", theme);
    } else {
      document.documentElement.dataset.theme = "light";
    }
  }, [theme, user]);

  useEffect(() => {
    if (user) {
      document.documentElement.dataset.colorPalette = colorPalette;
      localStorage.setItem("medicloud.color-palette", colorPalette);
    } else {
      document.documentElement.dataset.colorPalette = "default";
    }
  }, [colorPalette, user]);

  // Si el token no pudo renovarse (cookie vencida o revocada), vuelve al login en vez de dejar
  // la pantalla abierta sin sesion.
  useEffect(() => sessionStore.onSessionExpired(() => setUser(null)), []);

  useEffect(() => {
    // El plan del enlace de registro (/?register=true&plan=PRO) se guarda para el titular que se registre.
    if (!user) rememberPendingPlan(parsePlanParam(window.location.search));
    // Solo al abrir la página: iniciar sesión después no debe recordar ningún plan.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    if (!sessionStore.getAccessToken()) return;
    authApi
      .me()
      .then((profile) => {
        sessionStore.setUser(profile);
        setUser(profile);
      })
      .catch(() => {
        sessionStore.clear();
        setUser(null);
      });
  }, []);

  if (isConfirmStaff) {
    return <ConfirmStaffScreen onBackToLogin={() => window.location.assign("/")} />;
  }

  if (isPasswordReset) {
    return <PasswordResetScreen onBackToLogin={() => window.location.assign("/")} />;
  }

  if (isAcceptSharing) {
    return <AcceptSharingScreen onBackToLogin={() => window.location.assign("/")} />;
  }

  if (isShareView) {
    return <ShareViewScreen />;
  }

  if (isPublicPlans) {
    return <PublicPlansScreen />;
  }

  if (isTerms || isPrivacy) {
    return <LegalScreen document={isTerms ? "terms" : "privacy"} />;
  }

  if (!user) {
    return (
      <AuthScreen
        onAuthenticated={setUser}
        onVerifiedAndAuthenticated={(profile) => {
          // Primero se elige y paga el plan; los datos de la clínica se piden después (ver OnboardingGate).
          markClinicSetupPending(profile.id);
          claimPendingPlan(profile.id);
          setUser(profile);
        }}
      />
    );
  }

  return (
    <OnboardingGate user={user} setUser={setUser}>
      <AppShell
        user={user}
        setUser={setUser}
        theme={theme}
        setTheme={setTheme}
        colorPalette={colorPalette}
        setColorPalette={setColorPalette}
      />
    </OnboardingGate>
  );
}
