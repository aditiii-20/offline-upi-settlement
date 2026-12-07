package com.offlineupi.common.crypto;

/** Any failure to generate, parse, encrypt, decrypt or sign. Always unchecked. */
public class CryptoException extends RuntimeException {
    public CryptoException(String message) {
        super(message);
    }

    public CryptoException(String message, Throwable cause) {
        super(message, cause);
    }
}
