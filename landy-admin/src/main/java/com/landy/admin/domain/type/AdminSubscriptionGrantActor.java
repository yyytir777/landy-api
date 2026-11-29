package com.landy.admin.domain.type;

/** 서버 Pro 발급·회수의 행위자 종류다. 스토어 결제 출처와 섞지 않는다. */
public enum AdminSubscriptionGrantActor {
    ADMIN,
    DB_OPERATOR,
    MIGRATION
}
