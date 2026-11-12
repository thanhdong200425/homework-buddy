package com.dong.homeworkbuddy.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

class AppResultTest {
    @Test
    fun mapChangesOkValue() {
        val result: AppResult<Int> = AppResult.Ok(2)
        assertEquals(AppResult.Ok(4), result.map { it * 2 })
    }

    @Test
    fun mapKeepsError() {
        val result: AppResult<Int> = AppResult.Error(AppError.Network)
        assertEquals(AppResult.Error(AppError.Network), result.map { it * 2 })
    }
}
