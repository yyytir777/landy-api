package com.landy.core.rental.contract.implementation.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.Executors;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import com.landy.core.rental.contract.application.ContractPdfService;
import com.landy.core.rental.contract.infra.pdf.ContractPdfTemplateLoader;
import com.landy.core.rental.contract.infra.pdf.PdfBoxContractPdfRenderer;

class ContractPdfServiceTest {

    @Test
    void doesNotMixConcurrentRequests() throws Exception {
        ContractPdfService service = new ContractPdfService(new ContractPdfWriter(
                new ContractPdfValidator(),
                new ContractPdfFieldMapper(java.time.Clock.fixed(
                        java.time.Instant.parse("2026-10-06T16:00:00Z"), java.time.ZoneId.of("Asia/Seoul"))),
                new PdfBoxContractPdfRenderer(new ContractPdfTemplateLoader()),
                new SimpleMeterRegistry()));
        try (java.util.concurrent.ExecutorService executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Future<byte[]> first =
                    executor.submit(() -> service.generateContractPdf(ContractPdfSamples.withTenantName("첫째임차인")));
            java.util.concurrent.Future<byte[]> second =
                    executor.submit(() -> service.generateContractPdf(ContractPdfSamples.withTenantName("둘째임차인")));
            try (org.apache.pdfbox.pdmodel.PDDocument a = Loader.loadPDF(first.get());
                    org.apache.pdfbox.pdmodel.PDDocument b = Loader.loadPDF(second.get())) {
                assertThat(new PDFTextStripper().getText(a)).contains("첫째임차인").doesNotContain("둘째임차인");
                assertThat(new PDFTextStripper().getText(b)).contains("둘째임차인").doesNotContain("첫째임차인");
            }
        }
    }

    @Test
    void generatesAndRecordsSuccessAndFailure() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ContractPdfService service = new ContractPdfService(new ContractPdfWriter(
                new ContractPdfValidator(),
                new ContractPdfFieldMapper(java.time.Clock.fixed(
                        java.time.Instant.parse("2026-10-06T16:00:00Z"), java.time.ZoneId.of("Asia/Seoul"))),
                new PdfBoxContractPdfRenderer(new ContractPdfTemplateLoader()),
                registry));
        try (org.apache.pdfbox.pdmodel.PDDocument document =
                Loader.loadPDF(service.generateContractPdf(ContractPdfSamples.full()))) {
            assertThat(new PDFTextStripper().getText(document)).contains("김임차", "오십만");
        }
        assertThatThrownBy(() -> service.generateContractPdf(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(registry.get("pdf.export.duration")
                        .tag("outcome", "success")
                        .timer()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get("pdf.export.duration")
                        .tag("outcome", "failure")
                        .timer()
                        .count())
                .isEqualTo(1);
    }
}
