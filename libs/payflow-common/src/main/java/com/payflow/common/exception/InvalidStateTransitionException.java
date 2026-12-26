package com.payflow.common.exception;

/**
 * Thrown when an entity or payment attempts an illegal lifecycle state transition ({@code 409 Conflict}).
 */
public class InvalidStateTransitionException extends ConflictException {

    public static final String DEFAULT_ERROR_CODE = "INVALID_STATE_TRANSITION";
    public static final String DEFAULT_TITLE = "Invalid State Transition";

    public InvalidStateTransitionException(String message) {
        super(DEFAULT_ERROR_CODE, DEFAULT_TITLE, message);
    }

    public InvalidStateTransitionException(String currentState, String targetState) {
        super(
                DEFAULT_ERROR_CODE,
                DEFAULT_TITLE,
                "Cannot transition from " + currentState + " to " + targetState
        );
    }

    public InvalidStateTransitionException(String errorCode, String title, String message) {
        super(errorCode, title, message);
    }
}
