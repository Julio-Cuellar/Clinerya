package com.jclinical.payments.domain.pey;

/** Resultado de consulta, con distinción entre ausencia probada y consulta no concluyente. */
public sealed interface PeyChargeLookupResult permits PeyChargeLookupResult.Found, PeyChargeLookupResult.ConclusiveNotFound, PeyChargeLookupResult.Inconclusive {
    record Found(PeyCharge charge) implements PeyChargeLookupResult { }
    /** La ausencia solo es concluyente si Pey garantiza la semántica/ventana de consulta. */
    record ConclusiveNotFound() implements PeyChargeLookupResult { }
    record Inconclusive() implements PeyChargeLookupResult { }
}
