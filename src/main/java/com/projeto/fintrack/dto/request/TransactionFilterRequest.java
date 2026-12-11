package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

public record TransactionFilterRequest(
        @DateTimeFormat(pattern = "yyyy-MM-dd")
        LocalDate startDate,

        @DateTimeFormat(pattern = "yyyy-MM-dd")
        LocalDate endDate,

        TransactionType type,
        Long categoryId,
        Long accountId,

        @Min(value = 0, message = "page deve ser maior ou igual a 0")
        Integer page,

        @Min(value = 1, message = "size deve ser maior ou igual a 1")
        @Max(value = 100, message = "size deve ser menor ou igual a 100")
        Integer size
) {
    @AssertTrue(message = "startDate deve ser anterior ou igual a endDate")
    @Schema(hidden = true)
    public boolean isDateRangeValid() {
        return startDate == null || endDate == null || !startDate.isAfter(endDate);
    }

    public int pageNumber() {
        return page != null ? page : 0;
    }

    public int pageSize() {
        return size != null ? size : 10;
    }
}
