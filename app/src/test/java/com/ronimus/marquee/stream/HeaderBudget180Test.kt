package com.ronimus.marquee.stream

import org.junit.Assert.*
import org.junit.Test

class HeaderBudget180Test {
    @Test fun rejectsTooManyFields() {
        val budget = HeaderBudget(maxFields = 2)
        assertTrue(budget.accept(4))
        assertTrue(budget.accept(8))
        assertFalse(budget.accept(1))
    }
    @Test fun boundsAggregateSizeIncludingLineEndings() {
        val budget = HeaderBudget(maxChars = 10)
        assertTrue(budget.accept(3))
        assertTrue(budget.accept(3))
        assertFalse(budget.accept(1))
    }
    @Test fun rejectsOversizedAndInvalidLength() {
        val budget = HeaderBudget(maxChars = 10)
        assertFalse(budget.accept(Int.MAX_VALUE))
        assertFalse(budget.accept(-1))
        assertTrue(budget.accept(8))
    }
}
