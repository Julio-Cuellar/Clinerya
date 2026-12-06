package com.jclinical.accounting.infra.adapters.in.web;

import com.jclinical.accounting.domain.model.BankAccount;
import com.jclinical.accounting.domain.model.CreditAccountAlert;
import com.jclinical.accounting.domain.model.JournalEntry;
import com.jclinical.accounting.domain.model.JournalLine;
import com.jclinical.accounting.domain.model.OpeningBalanceSetup;
import com.jclinical.accounting.domain.ports.in.ManageOpeningBalancesUseCase;
import com.jclinical.accounting.infra.adapters.in.web.dto.BankAccountOpeningRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.CreateBankAccountRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.CreateOpeningBalanceSetupRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.UpdateBankAccountRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.CorrectBankAccountBalanceRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.DeactivateBankAccountRequest;
import com.jclinical.accounting.infra.adapters.in.web.dto.TransferFundsRequest;
import com.jclinical.users.infra.security.CurrentUserResolver;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpeningBalanceControllerTest {

    private final ManageOpeningBalancesUseCase useCase = mock(ManageOpeningBalancesUseCase.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final OpeningBalanceController controller = new OpeningBalanceController(useCase, currentUser);
    private final UUID actor = UUID.randomUUID();
    private final UUID clinic = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();
    private final LocalDate date = LocalDate.of(2026, 2, 12);

    @Test
    void getsOpeningBalancesAndHandlesMissingConfiguration() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.getOpeningBalances(actor, clinic)).thenReturn(Optional.of(setup(List.of(account()))));

        var present = controller.getOpeningBalances(clinic);

        assertEquals("Capital", present.getBody().capitalAccountName());
        assertEquals("Banco ****1234", account().displayName());
        assertEquals(1, present.getBody().bankAccounts().size());
        when(useCase.getOpeningBalances(actor, clinic)).thenReturn(Optional.empty());
        assertEquals(null, controller.getOpeningBalances(clinic).getBody());
    }

    @Test
    void createsOpeningBalancesWithOptionalBankAccountsAndAccountTypeParsing() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.configureOpeningBalances(eq(actor), eq(clinic), any())).thenReturn(setup(null));
        var request = new CreateOpeningBalanceSetupRequest(date, new BigDecimal("100"), new BigDecimal("50"),
                List.of(new BankAccountOpeningRequest("Banco", "Principal", "1234", "MXN",
                        new BigDecimal("100"), " credit ", " petty_cash ")), "Saldo inicial");

        var response = controller.createOpeningBalances(clinic, request);

        assertEquals(List.of(), response.getBody().bankAccounts());
        var captor = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.ConfigureOpeningBalancesCommand.class);
        verify(useCase).configureOpeningBalances(eq(actor), eq(clinic), captor.capture());
        assertEquals(com.jclinical.accounting.domain.model.BankAccountType.CREDIT,
                captor.getValue().bankAccounts().getFirst().accountType());
        assertEquals(com.jclinical.accounting.domain.model.OperationalAccountKind.PETTY_CASH,
                captor.getValue().bankAccounts().getFirst().accountKind());
    }

    @Test
    void createsOpeningBalancesWithNullAccountListAsEmpty() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.configureOpeningBalances(eq(actor), eq(clinic), any())).thenReturn(setup(List.of()));
        controller.createOpeningBalances(clinic, new CreateOpeningBalanceSetupRequest(date, BigDecimal.ZERO,
                BigDecimal.ZERO, null, null));
        var captor = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.ConfigureOpeningBalancesCommand.class);
        verify(useCase).configureOpeningBalances(eq(actor), eq(clinic), captor.capture());
        assertEquals(List.of(), captor.getValue().bankAccounts());
    }

    @Test
    void listsBankAccountsAndUsesDefaultsForMissingTypes() {
        when(useCase.listBankAccounts(clinic)).thenReturn(List.of(account()));

        var response = controller.listBankAccounts(clinic);

        assertEquals("DEBIT", response.getBody().getFirst().accountType());
        assertEquals("BANK", response.getBody().getFirst().accountKind());
        assertEquals("Banco", response.getBody().getFirst().bankName());
        verify(useCase).listBankAccounts(clinic);
    }

    @Test
    void listsCreditAlertsAsResponseDtos() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        var alert = new CreditAccountAlert(accountId, "Tarjeta", CreditAccountAlert.AlertType.PAYMENT_DUE,
                date, 2, "HIGH", "Pago próximo", "Pagar antes del corte");
        when(useCase.listCreditAccountAlerts(eq(actor), eq(clinic), any(LocalDate.class), eq(7))).thenReturn(List.of(alert));

        var response = controller.getCreditAlerts(clinic, 7);

        assertEquals("PAYMENT_DUE", response.getBody().getFirst().type());
        assertEquals("Pago próximo", response.getBody().getFirst().title());
    }

    @Test
    void createsBankAccountWithDefaultsForBlankTypes() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.createBankAccount(eq(actor), eq(clinic), any())).thenReturn(account());
        var request = new CreateBankAccountRequest("Banco", "", "1234", "MXN", BigDecimal.TEN,
                " ", null, date, null, null, null, null, null, null, null, null);

        var response = controller.createBankAccount(clinic, request);

        assertEquals("DEBIT", response.getBody().accountType());
        var captor = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.CreateBankAccountCommand.class);
        verify(useCase).createBankAccount(eq(actor), eq(clinic), captor.capture());
        assertEquals(com.jclinical.accounting.domain.model.BankAccountType.DEBIT, captor.getValue().accountType());
        assertEquals(com.jclinical.accounting.domain.model.OperationalAccountKind.BANK, captor.getValue().accountKind());
    }

    @Test
    void updatesAccountAndLeavesOptionalTypesNullWhenBlank() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.updateBankAccount(eq(actor), eq(clinic), eq(accountId), any())).thenReturn(account());
        var request = new UpdateBankAccountRequest("Banco", "Alias", "1234", "MXN", "", null,
                null, null, null, null, null, null, null, "Corrección");

        controller.updateBankAccount(clinic, accountId, request);

        var captor = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.UpdateBankAccountCommand.class);
        verify(useCase).updateBankAccount(eq(actor), eq(clinic), eq(accountId), captor.capture());
        assertEquals(null, captor.getValue().accountType());
        assertEquals(null, captor.getValue().accountKind());
    }

    @Test
    void correctsBalanceAndMapsJournalLines() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.correctBankAccountBalance(eq(actor), eq(clinic), eq(accountId), any())).thenReturn(journalEntry());

        var response = controller.correctBankAccountBalance(clinic, accountId,
                new CorrectBankAccountBalanceRequest(date, new BigDecimal("25"), "Ajuste"));

        assertEquals("Ajuste", response.getBody().description());
        assertEquals(new BigDecimal("25"), response.getBody().totalDebit());
    }

    @Test
    void deactivatesBankAccount() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.deactivateBankAccount(eq(actor), eq(clinic), eq(accountId), any())).thenReturn(account());
        assertEquals("Banco", controller.deactivateBankAccount(clinic, accountId,
                new DeactivateBankAccountRequest(date, "Cierre")).getBody().bankName());
    }

    @Test
    void mapsBankAccountMovements() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.listBankAccountMovements(actor, clinic, accountId)).thenReturn(List.of(
                new ManageOpeningBalancesUseCase.BankAccountMovement(UUID.randomUUID(), UUID.randomUUID(), date,
                        "Depósito", "MANUAL", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, new BigDecimal("110"))));

        var response = controller.listBankAccountMovements(clinic, accountId);

        assertEquals(new BigDecimal("110"), response.getBody().getFirst().balanceAfter());
        assertEquals("MANUAL", response.getBody().getFirst().sourceEventType());
    }

    @Test
    void transfersFundsAndMapsResult() {
        when(currentUser.getCurrentUserId()).thenReturn(actor);
        when(useCase.transferFunds(eq(actor), eq(clinic), any())).thenReturn(journalEntry());

        var response = controller.transferFunds(clinic, new TransferFundsRequest(accountId, UUID.randomUUID(),
                BigDecimal.TEN, date, "Traspaso"));

        assertEquals("Ajuste", response.getBody().description());
        var captor = org.mockito.ArgumentCaptor.forClass(ManageOpeningBalancesUseCase.TransferFundsCommand.class);
        verify(useCase).transferFunds(eq(actor), eq(clinic), captor.capture());
        assertEquals(BigDecimal.TEN, captor.getValue().amount());
    }

    private OpeningBalanceSetup setup(List<BankAccount> accounts) {
        return OpeningBalanceSetup.builder().id(UUID.randomUUID()).clinicId(clinic).entryDate(date)
                .cashOpeningAmount(BigDecimal.TEN).inventoryOpeningAmount(BigDecimal.ZERO)
                .totalOpeningAssets(BigDecimal.TEN).capitalAccountCode("30100").capitalAccountName("Capital")
                .notes("Inicial").bankAccounts(accounts).build();
    }

    private BankAccount account() {
        return BankAccount.builder().id(accountId).clinicId(clinic).bankName("Banco").accountLast4("1234")
                .openingBalance(BigDecimal.TEN).active(true).build();
    }

    private JournalEntry journalEntry() {
        return JournalEntry.builder().id(UUID.randomUUID()).clinicId(clinic).description("Ajuste").entryDate(date)
                .lines(List.of(JournalLine.builder().accountCode("10100").accountName("Banco")
                        .debit(new BigDecimal("25")).credit(BigDecimal.ZERO).build())).build();
    }
}
