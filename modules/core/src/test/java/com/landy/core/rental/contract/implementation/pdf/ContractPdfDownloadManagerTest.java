package com.landy.core.rental.contract.implementation.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContractPdfDownloadManagerTest {
    @Test
    void formatsRoomNamesAndFallsBackWithoutAnId() {
        assertThat(ContractPdfDownloadManager.filename("303")).isEqualTo("임대차계약서-303호.pdf");
        assertThat(ContractPdfDownloadManager.filename("303호")).isEqualTo("임대차계약서-303호.pdf");
        assertThat(ContractPdfDownloadManager.filename(null)).isEqualTo("임대차계약서.pdf");
        assertThat(ContractPdfDownloadManager.filename("A/B\r\n")).isEqualTo("임대차계약서-A_B.pdf");
    }
}
