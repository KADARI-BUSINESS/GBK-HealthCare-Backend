package com.gbkhealthcare.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StaffPasswordResetRequest(@NotBlank @Size(min = 12, max = 72) String newPassword) {}
