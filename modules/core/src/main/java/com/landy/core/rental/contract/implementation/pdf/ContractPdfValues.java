package com.landy.core.rental.contract.implementation.pdf;

import java.util.Map;
import java.util.Set;

public record ContractPdfValues(Map<String, String> text, Set<String> checks) {
    public ContractPdfValues {
        text = Map.copyOf(text);
        checks = Set.copyOf(checks);
    }
}
