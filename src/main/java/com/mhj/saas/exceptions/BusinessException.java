package com.mhj.saas.exceptions;

import lombok.Getter;

@Getter
public class BusinessException extends RuntimeException{

    private final String message;

    public BusinessException(final String message) {
        super(message);
        this.message = message;
    }
}
