package com.landy.contractocr.infra.slack;

/** Slack incoming webhook 본문({@code {"text":"…"}})이다. */
public record ContractOcrSlackPayload(String text) {}
