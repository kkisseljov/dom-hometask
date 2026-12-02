package dev.mugloar.backend.infrastructure.http;

public record HttpResponse(int httpStatus, String contentType, String body) {
}
