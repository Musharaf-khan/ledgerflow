package dev.ledgerflow.ledger.common;

import org.springframework.http.HttpStatus;

/** A request the ledger refuses. The code is stable, so clients can act on it. */
public class LedgerException extends RuntimeException {
    private final String code;
    private final HttpStatus status;

    private LedgerException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public String code() { return code; }
    public HttpStatus status() { return status; }

    public static LedgerException notFound(String what) {
        return new LedgerException(HttpStatus.NOT_FOUND, what + "_not_found", "No such " + what + ".");
    }

    public static LedgerException conflict(String code, String message) {
        return new LedgerException(HttpStatus.CONFLICT, code, message);
    }

    public static LedgerException invalid(String code, String message) {
        return new LedgerException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }
}
