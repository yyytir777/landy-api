package com.landy.core.rental.contract.infra.pdf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.font.PDFont;

/** 폰트의 실제 폭으로 줄바꿈·축소하며 글자를 조용히 잘라내지 않는다. */
final class PdfTextLayout {

    record Layout(float size, List<String> lines) {}

    static Layout fit(String id, String value, PDFont font, ContractPdfProfile.Position p) throws IOException {
        if (value.length() > 10000) throw new IllegalArgumentException(id + ": text too long");
        for (int cp : value.codePoints().toArray()) {
            if (Character.isISOControl(cp) && cp != '\n')
                throw new IllegalArgumentException(id + ": control character");
        }
        if (!p.multiline() && value.contains("\n")) throw new IllegalArgumentException(id + ": multiline not allowed");
        try {
            for (float size = p.fontSize(); size >= p.minFontSize(); size -= 0.25f) {
                List<String> lines = lines(value, font, size, p.width(), p.multiline());
                boolean fits = true;
                for (String line : lines) if (font.getStringWidth(line) * size / 1000f > p.width()) fits = false;
                if (fits && (lines.size() - 1) * size * 1.25f + size <= p.height()) return new Layout(size, lines);
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(id + ": unsupported glyph");
        }
        throw new IllegalArgumentException(id + ": text exceeds field bounds");
    }

    private static List<String> lines(String value, PDFont font, float size, float width, boolean multiline)
            throws IOException {
        if (!multiline) return List.of(value);
        List<String> result = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (int cp : value.codePoints().toArray()) {
            if (cp == '\n') {
                result.add(line.toString());
                line.setLength(0);
                continue;
            }
            String next = new String(Character.toChars(cp));
            if (!line.isEmpty() && font.getStringWidth(line + next) * size / 1000f > width) {
                result.add(line.toString());
                line.setLength(0);
            }
            line.append(next);
        }
        result.add(line.toString());
        return result;
    }
}
