package com.jclinical.payments.domain.jobs;

/** B11: da su caso formal a los intents en {@code REVIEW_REQUIRED} que no lo tienen (F-06). */
public interface FormalCases {

    /**
     * @param limit maximo de intents por llamada
     * @return cuantos casos nuevos se crearon
     */
    int openMissing(int limit);
}
