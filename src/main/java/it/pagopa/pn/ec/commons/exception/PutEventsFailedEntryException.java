package it.pagopa.pn.ec.commons.exception;

public class PutEventsFailedEntryException extends RuntimeException {

    public PutEventsFailedEntryException(String errorCode, String errorMessage) {
        super(String.format("PutEvents entry rejected by EventBridge: errorCode='%s', errorMessage='%s'", errorCode, errorMessage));
    }

}
