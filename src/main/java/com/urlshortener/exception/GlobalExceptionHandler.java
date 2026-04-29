package com.urlshortener.exception;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(UrlNotFoundException.class)
    public ResponseEntity<?> notFound(UrlNotFoundException ex) { return err(HttpStatus.NOT_FOUND, ex.getMessage()); }
    @ExceptionHandler(UrlExpiredException.class)
    public ResponseEntity<?> expired(UrlExpiredException ex) { return err(HttpStatus.GONE, ex.getMessage()); }
    @ExceptionHandler(AliasAlreadyExistsException.class)
    public ResponseEntity<?> conflict(AliasAlreadyExistsException ex) { return err(HttpStatus.CONFLICT, ex.getMessage()); }
    @ExceptionHandler(InvalidUrlException.class)
    public ResponseEntity<?> invalid(InvalidUrlException ex) { return err(HttpStatus.BAD_REQUEST, ex.getMessage()); }
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<?> rateLimit(RateLimitExceededException ex) { return err(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage()); }
    private ResponseEntity<?> err(HttpStatus s, String msg) {
        return ResponseEntity.status(s).body(Map.of("timestamp", LocalDateTime.now().toString(), "status", s.value(), "error", s.getReasonPhrase(), "message", msg));
    }
}
