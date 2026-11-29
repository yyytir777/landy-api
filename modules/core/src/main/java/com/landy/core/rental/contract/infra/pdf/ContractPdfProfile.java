package com.landy.core.rental.contract.infra.pdf;

import java.util.Map;

record ContractPdfProfile(String version, String sha256, Map<String, Position> fields) {
    record Position(
            int page,
            float x,
            float y,
            float width,
            float height,
            float fontSize,
            float minFontSize,
            boolean multiline,
            boolean checkbox,
            boolean mask,
            String align,
            Mask maskArea) {}

    record Mask(float x, float y, float width, float height, float red, float green, float blue) {}
}
