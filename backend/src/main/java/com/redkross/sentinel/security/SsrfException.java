package com.redkross.sentinel.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
public class SsrfException extends RuntimeException {
    public SsrfException(String message) {
        super(message);
    }
}
