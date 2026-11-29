package com.landy.core.rental.contract.infra.pdf;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.stereotype.Component;

import com.landy.core.rental.contract.implementation.pdf.ContractPdfRenderer;
import com.landy.core.rental.contract.implementation.pdf.ContractPdfValues;

/** 요청별 PDF 객체에 기입하여 원본·다른 요청과 상태를 공유하지 않는다. */
@Component
public class PdfBoxContractPdfRenderer implements ContractPdfRenderer {

    private final ContractPdfTemplateLoader contractPdfTemplateLoader;

    public PdfBoxContractPdfRenderer(ContractPdfTemplateLoader contractPdfTemplateLoader) {
        this.contractPdfTemplateLoader = contractPdfTemplateLoader;
    }

    @Override
    public byte[] render(String templateVersion, ContractPdfValues values) {
        ContractPdfTemplateLoader.Template template = contractPdfTemplateLoader.load(templateVersion);
        for (String id : values.text().keySet()) position(template, id, false);
        for (String id : values.checks()) position(template, id, true);
        try (PDDocument document = Loader.loadPDF(template.pdf());
                ByteArrayInputStream fontInput = new ByteArrayInputStream(template.font())) {
            PDType0Font font = PDType0Font.load(document, fontInput);
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                try (PDPageContentStream stream = new PDPageContentStream(
                        document, document.getPage(page), PDPageContentStream.AppendMode.APPEND, true, true)) {
                    for (Map.Entry<String, String> entry : values.text().entrySet()) {
                        ContractPdfProfile.Position p = position(template, entry.getKey(), false);
                        if (p.page() == page) drawText(stream, font, entry.getKey(), entry.getValue(), p);
                    }
                    for (String id : values.checks()) {
                        ContractPdfProfile.Position p = position(template, id, true);
                        if (p.page() == page) {
                            stream.setStrokingColor(0f);
                            stream.setLineWidth(0.8f);
                            stream.moveTo(p.x(), p.y() + p.height() / 2);
                            stream.lineTo(p.x() + p.width() / 3, p.y());
                            stream.lineTo(p.x() + p.width(), p.y() + p.height());
                            stream.stroke();
                        }
                    }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Lease PDF generation failed", e);
        }
    }

    private static ContractPdfProfile.Position position(
            ContractPdfTemplateLoader.Template template, String id, boolean checkbox) {
        ContractPdfProfile.Position p = template.profile().fields().get(id);
        if (p == null || p.checkbox() != checkbox) throw new IllegalArgumentException("Unknown lease PDF field");
        if (p.page() != 0
                || p.width() <= 0
                || p.height() <= 0
                || p.x() < 0
                || p.x() + p.width() > 595.30396f
                || p.y() < p.height()
                || p.y() + p.fontSize() > 841.8898f
                || p.minFontSize() < 7
                || p.fontSize() < p.minFontSize()) {
            throw new IllegalStateException("Invalid lease PDF profile");
        }
        return p;
    }

    private static void drawText(
            PDPageContentStream stream, PDType0Font font, String id, String value, ContractPdfProfile.Position p)
            throws IOException {
        PdfTextLayout.Layout layout = PdfTextLayout.fit(id, value, font, p);
        if (p.mask()) {
            ContractPdfProfile.Mask m = p.maskArea();
            if (m == null) throw new IllegalStateException("Missing lease PDF mask");
            stream.setNonStrokingColor(m.red(), m.green(), m.blue());
            stream.addRect(m.x(), m.y(), m.width(), m.height());
            stream.fill();
        }
        stream.setNonStrokingColor(0f);
        int row = 0;
        for (String line : layout.lines()) {
            float x = p.x();
            if ("center".equals(p.align())) x += (p.width() - font.getStringWidth(line) * layout.size() / 1000f) / 2;
            stream.beginText();
            stream.setFont(font, layout.size());
            stream.newLineAtOffset(x, p.y() - row++ * layout.size() * 1.25f);
            stream.showText(line);
            stream.endText();
        }
    }
}
