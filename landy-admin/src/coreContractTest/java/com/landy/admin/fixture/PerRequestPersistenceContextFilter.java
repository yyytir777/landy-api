package com.landy.admin.fixture;

import java.io.IOException;

import jakarta.persistence.EntityManager;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;

/**
 * {@code @Transactional} HTTP 통합 테스트에서도 요청마다 운영처럼 새 영속성 컨텍스트로 시작하게 한다.
 *
 * <p>운영에서는 사용자 경로의 core 매핑과 관리자 운영 매핑이 같은 행을 서로 다른 트랜잭션에서 읽고 쓴다. 테스트 트랜잭션 하나가
 * 모든 호출을 감싸면 앞 호출이 적재한 다른 매핑의 엔티티가 남아 오래된 값을 돌려주므로, 요청 전에는 앞선 변경을 flush한 뒤
 * 비우고, 성공한 요청은 변경을 flush한 뒤 비운다. 실패한 요청의 변경은 운영의 롤백처럼 버린다.
 */
public final class PerRequestPersistenceContextFilter implements Filter {

    private final EntityManager entityManager;

    public PerRequestPersistenceContextFilter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        entityManager.flush();
        entityManager.clear();
        try {
            chain.doFilter(request, response);
            if (((HttpServletResponse) response).getStatus() < 400) entityManager.flush();
        } finally {
            entityManager.clear();
        }
    }
}
