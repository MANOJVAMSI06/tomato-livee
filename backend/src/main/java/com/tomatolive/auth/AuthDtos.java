package com.tomatolive.auth;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {}

    public record RegisterRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 6, max = 100) String password,
            @NotBlank @Size(min = 2, max = 150) @JsonProperty("full_name") String fullName,
            String phone,
            Role role,
            @JsonProperty("restaurant_name") String restaurantName,
            String cuisine,
            Double lat,
            Double lng
    ) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {}

    public record AuthResponse(
            String token,
            @JsonProperty("user_id") String userId,
            @JsonProperty("actor_id") String actorId,
            String email,
            @JsonProperty("full_name") String fullName,
            Role role
    ) {}

    public record MeResponse(
            @JsonProperty("user_id") String userId,
            @JsonProperty("actor_id") String actorId,
            String email,
            @JsonProperty("full_name") String fullName,
            Role role
    ) {}
}
