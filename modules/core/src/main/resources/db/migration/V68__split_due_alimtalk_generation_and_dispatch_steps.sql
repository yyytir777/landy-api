-- 구버전 알림톡 trigger를 중단하고 실행을 마친 뒤 적용한다.
-- 기존 생성/발송 Step의 실행 ID와 재시작 문맥은 생성 Step으로 이어간다.
-- 과거 실행의 jobVersion은 보존하며 새 정의(v3)에만 별도 발송 Step이 생긴다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM batch_job_execution execution
        JOIN batch_job_instance instance USING (job_instance_id)
        WHERE instance.job_name = 'dueAlimtalkJob'
          AND execution.status IN ('STARTING', 'STARTED', 'STOPPING')
    ) THEN
        RAISE EXCEPTION 'Stop or recover active due alimtalk executions before splitting generation and dispatch steps';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM batch_step_execution old_step
        JOIN batch_step_execution new_step USING (job_execution_id)
        JOIN batch_job_execution execution USING (job_execution_id)
        JOIN batch_job_instance instance USING (job_instance_id)
        WHERE instance.job_name = 'dueAlimtalkJob'
          AND old_step.step_name = 'sendDueAlimtalkByUserStep'
          AND new_step.step_name = 'generateDueAlimtalkOutboxByUserStep'
    ) THEN
        RAISE EXCEPTION 'Conflicting due alimtalk generation step names in the same execution';
    END IF;
END $$;

UPDATE batch_step_execution step
SET step_name = 'generateDueAlimtalkOutboxByUserStep'
FROM batch_job_execution execution,
     batch_job_instance instance
WHERE step.job_execution_id = execution.job_execution_id
  AND execution.job_instance_id = instance.job_instance_id
  AND instance.job_name = 'dueAlimtalkJob'
  AND step.step_name = 'sendDueAlimtalkByUserStep';
