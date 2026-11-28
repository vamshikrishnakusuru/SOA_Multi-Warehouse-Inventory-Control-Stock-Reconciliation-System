package com.ecommerce.orderservice.exception;

public class OrderProcessingException extends RuntimeException {

    private final int statusCode;

    public OrderProcessingException(String message, int statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
