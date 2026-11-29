package com.landy.core.rental.contract.infra.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class ContractPdfTemplateTest {

    @Test
    void rejectsChangedTemplate() {
        ContractPdfTemplateLoader.Template template = new ContractPdfTemplateLoader().load("rental-v2");
        byte[] changed = template.pdf().clone();
        changed[100] ^= 1;
        assertThatThrownBy(() -> ContractPdfTemplateLoader.validateTemplate(changed, template.profile()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fingerprint");
    }

    @Test
    void loadsOriginalAndRejectsUnknownVersion() throws Exception {
        ContractPdfTemplateLoader loader = new ContractPdfTemplateLoader();
        try (PDDocument document = Loader.loadPDF(loader.load("rental-v2").pdf())) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            assertThat(document.getDocumentCatalog().getAcroForm()).isNull();
            for (org.apache.pdfbox.pdmodel.PDPage page : document.getPages()) {
                assertThat(page.getMediaBox().getWidth()).isEqualTo(595.30396f);
                assertThat(page.getCropBox().getHeight()).isEqualTo(841.8898f);
                assertThat(page.getRotation()).isZero();
                assertThat(page.getAnnotations()).isEmpty();
            }
        }
        assertThatThrownBy(() -> loader.load("../../other")).isInstanceOf(IllegalArgumentException.class);
    }
}
