-- 구버전의 배치 trigger를 중단하고 실행을 마친 뒤 새 버전과 함께 적용한다.
-- Job 이름도 JobInstance 식별의 일부이므로 기존 이력을 새 이름으로 이어야
-- 완료된 날짜가 새 실행으로 생성되거나 실패한 Step의 재시작 연결이 끊기지 않는다.
-- job_key는 identifying parameter로만 계산되므로 그대로 유지한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM batch_job_execution execution
        JOIN batch_job_instance instance USING (job_instance_id)
        WHERE instance.job_name IN (
            'dailyScheduledNotificationJob', 'dailyDueAlimtalkJob', 'dailySilentWakeupJob'
        )
          AND execution.status IN ('STARTING', 'STARTED', 'STOPPING')
    ) THEN
        RAISE EXCEPTION 'Stop or recover active batch executions before renaming batch jobs';
    END IF;
END $$;

UPDATE batch_step_execution step
SET step_name = renamed.new_step_name
FROM batch_job_execution execution,
     batch_job_instance instance,
     (VALUES
         ('dailyScheduledNotificationJob', 'generateScheduledNotificationsByUserStep', 'generateDailyNotificationByUserStep'),
         ('dailyScheduledNotificationJob', 'dispatchNotificationOutboxStep', 'dispatchDailyNotificationOutboxStep'),
         ('dailySilentWakeupJob', 'sendDailySilentWakeupStep', 'sendSilentWakeupStep')
     ) AS renamed(old_job_name, old_step_name, new_step_name)
WHERE step.job_execution_id = execution.job_execution_id
  AND execution.job_instance_id = instance.job_instance_id
  AND instance.job_name = renamed.old_job_name
  AND step.step_name = renamed.old_step_name;

UPDATE batch_job_instance instance
SET job_name = renamed.new_job_name
FROM (VALUES
    ('dailyScheduledNotificationJob', 'dailyNotificationJob'),
    ('dailyDueAlimtalkJob', 'dueAlimtalkJob'),
    ('dailySilentWakeupJob', 'silentWakeupJob')
) AS renamed(old_job_name, new_job_name)
WHERE instance.job_name = renamed.old_job_name;

-- 운영자가 설정한 cron과 enabled는 보존하고 스케줄 키만 맞춘다.
UPDATE batch_schedules
SET schedule_key = 'REFRESH_TOKEN_HISTORY_CLEANUP'
WHERE schedule_key = 'REFRESH_TOKEN_CLEANUP';
