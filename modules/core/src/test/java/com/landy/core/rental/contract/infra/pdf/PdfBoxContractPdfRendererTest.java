package com.landy.core.rental.contract.infra.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.implementation.pdf.ContractPdfValues;

class PdfBoxContractPdfRendererTest {

    @Test
    void rendersKoreanAndPreservesOnePage() throws Exception {
        PdfBoxContractPdfRenderer renderer = new PdfBoxContractPdfRenderer(new ContractPdfTemplateLoader());
        byte[] bytes = renderer.render(
                "rental-v2",
                new ContractPdfValues(
                        Map.of(
                                "tenant.name",
                                "홍길동",
                                "property.address",
                                "서울특별시 강남구 테헤란로 123",
                                "deposit.display",
                                "100,000,000",
                                "monthlyRent",
                                "오십만"),
                        Set.of("leaseKind.MONTHLY")));
        try (org.apache.pdfbox.pdmodel.PDDocument doc = Loader.loadPDF(bytes)) {
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
            boolean embeddedKorean = false;
            for (org.apache.pdfbox.cos.COSName name :
                    doc.getPage(0).getResources().getFontNames()) {
                org.apache.pdfbox.pdmodel.font.PDFont font =
                        doc.getPage(0).getResources().getFont(name);
                if (font.getName().contains("NanumGothic")) embeddedKorean |= font.isEmbedded();
            }
            assertThat(embeddedKorean).isTrue();
            assertThat(new PDFTextStripper().getText(doc)).contains("홍길동", "100,000,000", "테헤란로");
        }
        Path output = Path.of(System.getProperty("landy.repoRoot"), "local/pdf/lease-contract-page1.pdf");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);
    }

    @Test
    void rejectsOverflowAndUnsupportedCharactersWithoutExposingInput() {
        PdfBoxContractPdfRenderer renderer = new PdfBoxContractPdfRenderer(new ContractPdfTemplateLoader());
        for (String input : new String[] {"긴이름".repeat(100), "비밀😀", "비밀\u0000"}) {
            assertThatThrownBy(() ->
                            renderer.render("rental-v2", new ContractPdfValues(Map.of("tenant.name", input), Set.of())))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("tenant.name")
                    .hasMessageNotContaining("비밀");
        }
    }
}
