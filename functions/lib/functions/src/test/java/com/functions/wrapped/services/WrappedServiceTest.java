package com.functions.wrapped.services;

import static org.junit.Assert.assertEquals;

import java.time.LocalDate;

import org.junit.Test;

import com.functions.wrapped.models.SportshubWrappedData.DateRange;

public class WrappedServiceTest {
    @Test
    public void calculateDateRange_usesTodayDuringRequestedYear() {
        DateRange range = WrappedService.calculateDateRange(2026, LocalDate.of(2026, 12, 10));

        assertEquals("2026-01-01", range.getFrom());
        assertEquals("2026-12-10", range.getTo());
    }

    @Test
    public void calculateDateRange_capsAtYearEndForPastYears() {
        DateRange range = WrappedService.calculateDateRange(2026, LocalDate.of(2027, 1, 15));

        assertEquals("2026-01-01", range.getFrom());
        assertEquals("2026-12-31", range.getTo());
    }
}
