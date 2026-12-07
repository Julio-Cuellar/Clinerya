package com.jclinical.billing.infra.adapters.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jclinical.billing.domain.stripe.SubscriptionRecord;
import com.jclinical.billing.domain.stripe.SubscriptionRepositoryPort;
import com.jclinical.billing.infra.adapters.in.web.dto.CheckoutRequestBody;
import com.jclinical.billing.infra.adapters.out.stripe.CheckoutCommand;
import com.jclinical.billing.infra.adapters.out.stripe.InvoiceSummary;
import com.jclinical.billing.infra.adapters.out.stripe.StripeGateway;
import com.jclinical.core.plan.ClinicOwnerPort;
import com.jclinical.core.plan.ClinicPlanCode;
import com.jclinical.core.security.ClinicAccessDeniedException;
import com.jclinical.users.domain.model.User;
import com.jclinical.users.infra.security.CurrentUserResolver;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingControllerTest {

    private final UUID clinicId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final StripeGateway gateway = mock(StripeGateway.class);
    private final SubscriptionRepositoryPort subscriptions = mock(SubscriptionRepositoryPort.class);
    private final ClinicOwnerPort owners = mock(ClinicOwnerPort.class);
    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private final BillingController controller = new BillingController(gateway, subscriptions, owners, resolver, "http://localhost:5173");

    private void loginAs(UUID userId) {
        when(resolver.getCurrentUser()).thenReturn(User.builder().id(userId).build());
        when(owners.findOwnerUserId(clinicId)).thenReturn(Optional.of(ownerId));
    }

    @Test
    void ownerStartsACheckoutAndGetsTheStripeUrl() {
        loginAs(ownerId);
        when(gateway.createCheckoutUrl(any(), anyString())).thenReturn("https://checkout.stripe.com/c/pay/cs_test_1");

        var response = controller.checkout(clinicId, new CheckoutRequestBody("pro", 2), "key-1");

        assertEquals(200, response.getStatusCode().value());
        assertEquals("https://checkout.stripe.com/c/pay/cs_test_1", response.getBody().url());
        verify(gateway).createCheckoutUrl(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 2), "key-1");
    }

    private SubscriptionRecord previousSubscription() {
        return new SubscriptionRecord("sub_old", clinicId, "cus_1", ClinicPlanCode.PRO, 0, 0L, null, null);
    }

    @Test
    void theFirstCheckoutOfAClinicIncludesTheFourteenDayTrial() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.empty());
        when(gateway.createCheckoutUrl(any(), anyString())).thenReturn("https://x");

        controller.checkout(clinicId, new CheckoutRequestBody("PRO", 0), "k");

        verify(gateway).createCheckoutUrl(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 0, true), "k");
    }

    @Test
    void aClinicThatAlreadyHadASubscriptionPaysFromTheStartWithoutATrial() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.of(previousSubscription()));
        when(gateway.createCheckoutUrl(any(), anyString())).thenReturn("https://x");

        controller.checkout(clinicId, new CheckoutRequestBody("PRO", 0), "k");

        verify(gateway).createCheckoutUrl(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 0, false), "k");
    }

    @Test
    void theTrialIsOfferedOnlyBeforeTheFirstSubscription() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.empty());
        assertEquals(true, controller.trial(clinicId).getBody().available());

        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.of(previousSubscription()));
        assertEquals(false, controller.trial(clinicId).getBody().available());
    }

    @Test
    void onlyTheOwnerCanAskIfTheTrialIsAvailable() {
        loginAs(UUID.randomUUID());

        assertThrows(ClinicAccessDeniedException.class, () -> controller.trial(clinicId));
    }

    @Test
    void generatesAnIdempotencyKeyWhenTheClientSendsNone() {
        loginAs(ownerId);
        when(gateway.createCheckoutUrl(any(), anyString())).thenReturn("https://x");

        controller.checkout(clinicId, new CheckoutRequestBody("PLUS", 0), null);

        verify(gateway).createCheckoutUrl(any(), org.mockito.ArgumentMatchers.argThat(key -> key != null && !key.isBlank()));
    }

    @Test
    void onlyTheOwnerCanPayOrOpenThePortal() {
        loginAs(UUID.randomUUID());

        assertThrows(ClinicAccessDeniedException.class,
                () -> controller.checkout(clinicId, new CheckoutRequestBody("PRO", 0), "k"));
        assertThrows(ClinicAccessDeniedException.class, () -> controller.portal(clinicId));
        verify(gateway, never()).createCheckoutUrl(any(), anyString());
    }

    @Test
    void rejectsUnknownPlansAndNegativeExtras() {
        loginAs(ownerId);

        assertThrows(IllegalArgumentException.class,
                () -> controller.checkout(clinicId, new CheckoutRequestBody("ESENCIAL", 0), "k"));
        assertThrows(IllegalArgumentException.class,
                () -> controller.checkout(clinicId, new CheckoutRequestBody("PRO", -1), "k"));
        assertThrows(IllegalArgumentException.class,
                () -> controller.checkout(clinicId, new CheckoutRequestBody(null, 0), "k"));
    }

    @Test
    void portalUsesTheStripeCustomerOfTheClinic() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.of(
                new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 0, 0L, null, null)));
        when(gateway.createPortalUrl("cus_1", "http://localhost:5173/configuracion")).thenReturn("https://billing.stripe.com/p/session/x");

        assertEquals("https://billing.stripe.com/p/session/x", controller.portal(clinicId).getBody().url());
    }

    @Test
    void portalWithoutASubscriptionIsAConflictNotAServerError() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> controller.portal(clinicId));
    }

    @Test
    void ownerSeesTheBillingHistoryOfTheStripeCustomer() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.of(
                new SubscriptionRecord("sub_1", clinicId, "cus_1", ClinicPlanCode.PRO, 0, 0L, null, null)));
        InvoiceSummary invoice = new InvoiceSummary("in_1", "ABC-0001", Instant.parse("2026-12-07T16:23:33Z"),
                59900L, "mxn", "paid", "https://invoice.stripe.com/i/x", "https://pay.stripe.com/invoice/x/pdf");
        when(gateway.listInvoices("cus_1")).thenReturn(List.of(invoice));

        var response = controller.invoices(clinicId);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(List.of(invoice), response.getBody());
    }

    @Test
    void billingHistoryIsEmptyWhileTheClinicHasNoStripeCustomer() {
        loginAs(ownerId);
        when(subscriptions.findByClinicId(clinicId)).thenReturn(Optional.empty());

        assertEquals(List.of(), controller.invoices(clinicId).getBody());
        verify(gateway, never()).listInvoices(anyString());
    }

    @Test
    void onlyTheOwnerSeesTheBillingHistory() {
        loginAs(UUID.randomUUID());

        assertThrows(ClinicAccessDeniedException.class, () -> controller.invoices(clinicId));
        verify(gateway, never()).listInvoices(anyString());
    }

    @Test
    void checkoutPassesTheChosenStoragePackageToTheGateway() {
        loginAs(ownerId);
        when(gateway.createCheckoutUrl(any(), anyString())).thenReturn("https://checkout.stripe.com/c/pay/cs_test_2");

        controller.checkout(clinicId, new CheckoutRequestBody("PRO", 1, 50), "key-2");

        verify(gateway).createCheckoutUrl(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 1, 50), "key-2");
    }

    @Test
    void checkoutRejectsAStoragePackageThatIsNotInTheCatalog() {
        loginAs(ownerId);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> controller.checkout(clinicId, new CheckoutRequestBody("PRO", 0, 33), "k"));
    }
}
