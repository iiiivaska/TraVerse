package com.traverse.adapters

import com.traverse.domain.RedactorPort

/**
 * Layer-2 platform adapter scaffold (ADR-003 Redactor funnel).
 */
public class BasicRedactor : RedactorPort {
    private val coordRegex = Regex("""-?\d{1,3}\.\d{3,}""")

    override fun scrubMessage(raw: String): String = coordRegex.replace(raw, "[REDACTED_COORD]")
}
