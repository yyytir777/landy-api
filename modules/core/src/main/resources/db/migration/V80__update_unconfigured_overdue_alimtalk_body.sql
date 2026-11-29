-- 승인 본문의 새 사본은 아직 운영자가 구성하지 않은 기본 행에만 적용한다.
-- 같은 seed 본문이 남아 있어도 채널/템플릿이 설정됐거나 켜진 행은 공급자 원본과 짝을 확인할 수 없어 건드리지 않는다.
-- 운영 중인 템플릿 사본은 관리자가 승인 원본을 확인한 뒤 기존 설정 API에서 동기화한다.
UPDATE alimtalk_templates
SET body = $approved$미납 알림

임대료 미납 안내
#{세입자명}님,
납부일이 #{경과일}일 지났습니다. ⏰

- 세대 정보: #{세대정보}
- 납부액: 총 #{납부액}원

본 메시지는 임대인의 요청으로 Landy를 통해 발송되었습니다.

이미 납부하셨다면 별도 조치하지 않으셔도 됩니다.$approved$,
    updated_at = now()
WHERE type = 'OVERDUE'
  AND deleted_at IS NULL
  AND enabled = false
  AND pf_id = ''
  AND template_id = ''
  AND body = '#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다. (#{경과일}일 경과)';
