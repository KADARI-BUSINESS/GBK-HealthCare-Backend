package com.gbkhealthcare.patient;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PrescriptionItemRequestTest {
    private PrescriptionRequest request(String dose, String quantity, String route) {
        return new PrescriptionRequest(null, List.of(new PrescriptionItemRequest("Synthetic medicine", dose, route,
                "Morning and night", "3 days", new BigDecimal(quantity), null, LocalDate.of(2026, 12, 14))), null);
    }
    @Test void rejectsFractionalWholeTabletQuantityThroughNestedValidation() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(request("1 tablet", "5.96", "Oral")).stream()
                    .anyMatch(v -> v.getPropertyPath().toString().endsWith("wholeTabletQuantityValid")));
            assertTrue(validator.validate(request("2 tablets", "12.00", "Oral")).isEmpty());
            assertTrue(validator.validate(request("1 tablet", "6", "Oral")).isEmpty());
        }
    }
    @Test void preservesDecimalQuantitiesAndRejectsNumericRoute() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(request("2.5 mL", "7.5", "Oral")).isEmpty());
            assertTrue(validator.validate(request("1 tablet", "6", "1")).stream()
                    .anyMatch(v -> v.getPropertyPath().toString().endsWith("routeTextValid")));
        }
    }
}
