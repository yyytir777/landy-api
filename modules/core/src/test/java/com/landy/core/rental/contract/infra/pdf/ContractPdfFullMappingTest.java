package com.landy.core.rental.contract.infra.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.implementation.pdf.ContractPdfFieldMapper;
import com.landy.core.rental.contract.implementation.pdf.ContractPdfSamples;

class ContractPdfFullMappingTest {
    @Test
    void fillsStoredDataAndPreservesUnavailableFields() throws Exception {
        ContractPdfTemplateLoader loader = new ContractPdfTemplateLoader();
        byte[] bytes = new PdfBoxContractPdfRenderer(loader)
                .render(
                        "rental-v2",
                        new ContractPdfFieldMapper(java.time.Clock.fixed(
                                        java.time.Instant.parse("2026-10-06T16:00:00Z"),
                                        java.time.ZoneId.of("Asia/Seoul")))
                                .map(ContractPdfSamples.full()));
        try (PDDocument doc = Loader.loadPDF(bytes);
                PDDocument original = Loader.loadPDF(loader.load("rental-v2").pdf())) {
            assertThat(new PDFTextStripper().getText(doc))
                    .contains(
                            "김임차",
                            "010-1234-5678",
                            "010-2345-6789",
                            "100,000,000",
                            "301호",
                            "월 관리비: 금 십만 (₩ 100,000)원",
                            "선불로");
            assertThat(doc.getNumberOfPages()).isEqualTo(1);
            // 관리비와 작성일 사이의 특약 여백은 보존한다.
            java.awt.image.BufferedImage a = new PDFRenderer(original).renderImage(0);
            java.awt.image.BufferedImage b = new PDFRenderer(doc).renderImage(0);
            // 작성일 마스크가 바로 위의 원본 확인 문구를 가리지 않는다.
            assertThat(b.getRGB(40, 635, 510, 13, null, 0, 510)).isEqualTo(a.getRGB(40, 635, 510, 13, null, 0, 510));
            assertThat(b.getRGB(40, 550, 510, 85, null, 0, 510)).isEqualTo(a.getRGB(40, 550, 510, 85, null, 0, 510));
        }
        Path output = Path.of(System.getProperty("landy.repoRoot"), "local/pdf/lease-contract-full.pdf");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);
        try (PDDocument preview = Loader.loadPDF(bytes)) {
            javax.imageio.ImageIO.write(
                    new PDFRenderer(preview).renderImageWithDPI(0, 110),
                    "png",
                    output.resolveSibling("contract-preview.png").toFile());
        }
    }
}
