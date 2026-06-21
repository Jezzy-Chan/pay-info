package com.payinfo.sync.application.dto;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class PaymentBillFile implements AutoCloseable {

    private final InputStream inputStream;
    private final PostReadValidator postReadValidator;

    private PaymentBillFile(InputStream inputStream, PostReadValidator postReadValidator) {
        this.inputStream = Objects.requireNonNull(inputStream, "inputStream");
        this.postReadValidator = Objects.requireNonNull(postReadValidator, "postReadValidator");
    }

    /**
     * Creates a bill file wrapper around a streaming SDK response.
     *
     * @param inputStream payment platform bill stream
     * @param postReadValidator validation that must run after the stream reaches EOF
     * @return bill file wrapper
     */
    public static PaymentBillFile of(InputStream inputStream, PostReadValidator postReadValidator) {
        return new PaymentBillFile(inputStream, postReadValidator);
    }

    /**
     * Returns the platform bill stream.
     *
     * @return bill stream
     */
    public InputStream inputStream() {
        return inputStream;
    }

    /**
     * Runs integrity validation after the streaming parser has consumed the file.
     */
    public void validateAfterRead() {
        postReadValidator.validate();
    }

    @Override
    public void close() throws IOException {
        inputStream.close();
    }

    @FunctionalInterface
    public interface PostReadValidator {

        /**
         * Validates provider-specific stream integrity after consumption.
         */
        void validate();
    }
}
