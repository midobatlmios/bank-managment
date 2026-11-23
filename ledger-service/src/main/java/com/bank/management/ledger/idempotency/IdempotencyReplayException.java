package com.bank.management.ledger.idempotency;

public final class IdempotencyReplayException extends RuntimeException {
    private final IdempotencyRecord storedResponse;

    public IdempotencyReplayException(IdempotencyRecord storedResponse) {
        super("An idempotency record was created concurrently; replay its stored response");
        this.storedResponse = storedResponse;
    }

    public IdempotencyRecord getStoredResponse() {
        return storedResponse;
    }
}
