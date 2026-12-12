package com.jclinical.payments.domain.review;

/** La acción exige un rol que el actor no tiene. */
public class NotAuthorizedException extends RuntimeException {

    public NotAuthorizedException(String message) {
        super(message);
    }
}
