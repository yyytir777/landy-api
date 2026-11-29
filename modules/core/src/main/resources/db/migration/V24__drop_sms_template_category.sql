-- 문자 템플릿은 이름과 본문만으로 관리하므로 더 이상 사용하지 않는 분류를 제거한다.
ALTER TABLE sms_templates
    DROP CONSTRAINT IF EXISTS sms_templates_category_check;

ALTER TABLE sms_templates
    DROP COLUMN IF EXISTS category;
