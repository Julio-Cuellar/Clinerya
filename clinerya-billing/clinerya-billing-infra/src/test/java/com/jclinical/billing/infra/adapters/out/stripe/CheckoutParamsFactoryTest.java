package com.jclinical.billing.infra.adapters.out.stripe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jclinical.core.plan.ClinicPlanCode;
import com.stripe.param.checkout.SessionCreateParams;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CheckoutParamsFactoryTest {

    private final UUID clinicId = UUID.randomUUID();
    private final CheckoutParamsFactory factory = new CheckoutParamsFactory("http://localhost:5173");

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(CheckoutCommand command) {
        SessionCreateParams params = factory.create(command);
        return params.toMap();
    }

    @Test
    @SuppressWarnings("unchecked")
    void buildsATrialSubscriptionWithMandatoryCardAndServerSidePrices() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0));

        assertEquals("subscription", params.get("mode"));
        assertEquals("always", params.get("payment_method_collection"));
        assertEquals(clinicId.toString(), params.get("client_reference_id"));
        Map<String, Object> subscriptionData = (Map<String, Object>) params.get("subscription_data");
        assertEquals(14L, ((Number) subscriptionData.get("trial_period_days")).longValue());
        Map<String, String> metadata = (Map<String, String>) subscriptionData.get("metadata");
        assertEquals(clinicId.toString(), metadata.get("clinicId"));
        assertEquals("PRO", metadata.get("planCode"));
        assertEquals("0", metadata.get("extraUsers"));

        List<Object> items = (List<Object>) params.get("line_items");
        assertEquals(1, items.size());
        Map<String, Object> item = (Map<String, Object>) items.get(0);
        Map<String, Object> priceData = (Map<String, Object>) item.get("price_data");
        assertEquals("mxn", priceData.get("currency"));
        assertEquals(59900L, ((Number) priceData.get("unit_amount")).longValue());
        Map<String, Object> recurring = (Map<String, Object>) priceData.get("recurring");
        assertEquals("month", recurring.get("interval"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesOutTheTrialWhenTheClinicAlreadyHadASubscription() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 0, false));

        Map<String, Object> subscriptionData = (Map<String, Object>) params.get("subscription_data");
        assertFalse(subscriptionData.containsKey("trial_period_days"));
        assertEquals("always", params.get("payment_method_collection"));
        assertEquals("PRO", ((Map<String, String>) subscriptionData.get("metadata")).get("planCode"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addsExtraUsersAsASeparateLineWithTheirOwnPrice() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PLUS, 3));

        List<Object> items = (List<Object>) params.get("line_items");
        assertEquals(2, items.size());
        Map<String, Object> extra = (Map<String, Object>) items.get(1);
        assertEquals(3L, ((Number) extra.get("quantity")).longValue());
        assertEquals(5000L, ((Number) ((Map<String, Object>) extra.get("price_data")).get("unit_amount")).longValue());
        Map<String, Object> subscriptionData = (Map<String, Object>) params.get("subscription_data");
        assertEquals("3", ((Map<String, String>) subscriptionData.get("metadata")).get("extraUsers"));
    }

    @Test
    void returnUrlsGoBackToTheFrontendWithoutGrantingAnything() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.MAX, 0));

        String success = (String) params.get("success_url");
        String cancel = (String) params.get("cancel_url");
        assertTrue(success.startsWith("http://localhost:5173/"));
        assertTrue(success.contains("{CHECKOUT_SESSION_ID}"));
        assertTrue(cancel.startsWith("http://localhost:5173/"));
        assertFalse(success.contains(clinicId.toString()));
    }

    @Test
    void rejectsNegativeExtraUsers() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckoutCommand(clinicId, ClinicPlanCode.PLUS, -1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void addsAStoragePackageAsItsOwnLineAndRecordsTheBytesInTheMetadata() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 50));

        List<Object> items = (List<Object>) params.get("line_items");
        assertEquals(2, items.size());
        Map<String, Object> storage = (Map<String, Object>) items.get(1);
        assertEquals(1L, ((Number) storage.get("quantity")).longValue());
        Map<String, Object> priceData = (Map<String, Object>) storage.get("price_data");
        assertEquals(5500L, ((Number) priceData.get("unit_amount")).longValue());
        assertEquals("Almacenamiento extra 50 GB",
                ((Map<String, Object>) priceData.get("product_data")).get("name"));
        Map<String, Object> subscriptionData = (Map<String, Object>) params.get("subscription_data");
        assertEquals(String.valueOf(50L * 1024 * 1024 * 1024),
                ((Map<String, String>) subscriptionData.get("metadata")).get("extraStorageBytes"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void withoutAStoragePackageTheMetadataStatesZeroBytesAndNoExtraLine() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PLUS, 0, 0));

        assertEquals(1, ((List<Object>) params.get("line_items")).size());
        Map<String, Object> subscriptionData = (Map<String, Object>) params.get("subscription_data");
        assertEquals("0", ((Map<String, String>) subscriptionData.get("metadata")).get("extraStorageBytes"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void usersAndStorageCanBeBoughtTogether() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.PLUS, 2, 20));

        assertEquals(3, ((List<Object>) params.get("line_items")).size());
    }

    @Test
    void onlyThePackagesOfTheCatalogCanBeBought() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 30));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, -20));
    }

    @Test
    @SuppressWarnings("unchecked")
    void maxIsCappedSoItCanBuyAStoragePackageAtItsMonthlyPrice() {
        Map<String, Object> params = map(new CheckoutCommand(clinicId, ClinicPlanCode.MAX, 0, 100));

        List<Object> items = (List<Object>) params.get("line_items");
        assertEquals(2, items.size());
        Map<String, Object> plan = (Map<String, Object>) ((Map<String, Object>) items.get(0)).get("price_data");
        assertEquals(290000L, ((Number) plan.get("unit_amount")).longValue());
        Map<String, Object> storage = (Map<String, Object>) ((Map<String, Object>) items.get(1)).get("price_data");
        assertEquals(9900L, ((Number) storage.get("unit_amount")).longValue());
    }

    @Test
    void theCommandConvertsThePackageToBytes() {
        assertEquals(100L * 1024 * 1024 * 1024, new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0, 100).extraStorageBytes());
        assertEquals(0L, new CheckoutCommand(clinicId, ClinicPlanCode.PRO, 0).extraStorageBytes());
    }
}
