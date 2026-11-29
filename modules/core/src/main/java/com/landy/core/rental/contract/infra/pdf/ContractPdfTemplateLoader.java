package com.landy.core.rental.contract.infra.pdf;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

/** 배포한 원본과 좌표 프로필의 일치 여부를 검증한다. */
@Component
public class ContractPdfTemplateLoader {

    private final Template template;

    public ContractPdfTemplateLoader() {
        try {
            byte[] pdf = resource("template.pdf");
            ContractPdfProfile profile =
                    JsonMapper.builder().build().readValue(resource("profile.json"), ContractPdfProfile.class);
            validateTemplate(pdf, profile);
            template = new Template(pdf, resource("font.ttf"), profile);
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Lease PDF resources unavailable", e);
        }
    }

    public Template load(String version) {
        if (!"rental-v2".equals(version)) throw new IllegalArgumentException("templateVersion: unsupported");
        return template;
    }

    /** 원본과 프로필이 함께 교체되었는지 확인하고 다른 문서의 좌표 적용을 막는다. */
    static void validateTemplate(byte[] pdf, ContractPdfProfile profile) throws IOException, NoSuchAlgorithmException {
        if (!"rental-v2".equals(profile.version())
                || !profile.sha256()
                        .equals(HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)))) {
            throw new IllegalStateException("Lease PDF template fingerprint mismatch");
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            if (document.getNumberOfPages() != 1
                    || document.getDocumentCatalog().getAcroForm() != null) {
                throw new IllegalStateException("Lease PDF template structure mismatch");
            }
            for (PDPage page : document.getPages()) {
                if (page.getRotation() != 0
                        || page.getMediaBox().getWidth() != 595.30396f
                        || page.getMediaBox().getHeight() != 841.8898f
                        || page.getCropBox().getWidth() != 595.30396f
                        || page.getCropBox().getHeight() != 841.8898f
                        || page.getMediaBox().getLowerLeftX() != 0
                        || page.getMediaBox().getLowerLeftY() != 0
                        || page.getCropBox().getLowerLeftX() != 0
                        || page.getCropBox().getLowerLeftY() != 0) {
                    throw new IllegalStateException("Lease PDF page geometry mismatch");
                }
            }
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream input =
                ContractPdfTemplateLoader.class.getResourceAsStream("/contracts/lease/rental-v2/" + name)) {
            if (input == null) throw new IOException("Missing lease PDF resource: " + name);
            return input.readAllBytes();
        }
    }

    record Template(byte[] pdf, byte[] font, ContractPdfProfile profile) {}
}
