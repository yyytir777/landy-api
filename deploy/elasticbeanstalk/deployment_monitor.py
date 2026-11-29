#!/usr/bin/env python3
"""EB 배포의 현재 서비스 대상과 버전을 읽기 전용 AWS API로 확인한다.

일반 배포 완료는 구 JVM의 배치/비동기 작업 종료를 보장하지 않는다. ASG에서
은퇴 중인 구 대상의 ALB draining 표시와 종료된 EB health 기록은 기다리지 않는다.
"""

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import json
import math
import os
from pathlib import Path
import re
import subprocess
import sys
import time


class MonitorError(Exception):
    pass


class DeadlineExceeded(MonitorError):
    pass


class TransientAwsError(MonitorError):
    pass


class Deadline:
    def __init__(self, seconds, clock=time.monotonic, sleep=time.sleep):
        self.clock = clock
        self.sleep = sleep
        self.end = clock() + seconds

    def remaining(self):
        remaining = self.end - self.clock()
        if remaining <= 0:
            raise DeadlineExceeded("Deployment observation deadline exceeded; AWS may still be updating.")
        return remaining

    def pause(self, seconds):
        self.sleep(min(seconds, self.remaining()))
        self.remaining()


class AwsCli:
    def __init__(self, deadline, run=subprocess.run):
        self.deadline = deadline
        self.run = run

    def call(self, service, operation, *arguments):
        command = [
            "aws", service, operation, *arguments, "--output", "json", "--no-cli-pager",
            "--cli-connect-timeout", "3", "--cli-read-timeout", "10",
        ]
        environment = dict(os.environ, AWS_RETRY_MODE="standard", AWS_MAX_ATTEMPTS="2")
        for attempt in range(2):
            remaining = self.deadline.remaining()
            try:
                result = self.run(
                    command, capture_output=True, text=True, env=environment,
                    timeout=min(30.0, remaining), check=False,
                )
            except subprocess.TimeoutExpired as error:
                self.deadline.remaining()
                problem = TransientAwsError(f"AWS {service} {operation} timed out")
                if attempt:
                    raise problem from error
            except OSError as error:
                raise MonitorError(f"Cannot execute AWS CLI: {error}") from error
            else:
                self.deadline.remaining()
                if result.returncode == 0:
                    try:
                        payload = json.loads(result.stdout)
                    except (ValueError, TypeError) as error:
                        raise MonitorError(f"AWS {service} {operation} returned invalid JSON") from error
                    if not isinstance(payload, dict):
                        raise MonitorError(f"AWS {service} {operation} returned a non-object response")
                    # CLI-supported operations are automatically paginated. DescribeInstancesHealth
                    # has no CLI paginator; a remaining token must never masquerade as a full set.
                    if payload.get("NextToken") or payload.get("NextMarker"):
                        raise MonitorError(f"AWS {service} {operation} returned an incomplete paginated snapshot")
                    return payload
                # AccessDenied, invalid identifiers, missing resources and schema errors are fatal.
                # Only transport/timeouts, throttling and explicit service 5xx failures are retried.
                message = result.stderr.strip()
                fatal = re.search(
                    r"AccessDenied|Unauthorized|Invalid(?:Parameter|Instance|Environment)|"
                    r"ValidationError|NotFound|NoSuch|MissingParameter|UnrecognizedClient|"
                    r"ExpiredToken|SignatureDoesNotMatch|AuthFailure",
                    message, re.IGNORECASE,
                )
                if fatal or not re.search(
                    r"Throttl|TooManyRequests|RequestLimitExceeded|RequestTimeout|"
                    r"Read timeout|Connect timeout|Connection (?:reset|closed)|"
                    r"Could not connect to the endpoint|EndpointConnectionError|"
                    r"ServiceUnavailable|InternalFailure|InternalError|\b50[0234]\b",
                    message, re.IGNORECASE,
                ):
                    raise MonitorError(f"AWS {service} {operation} failed: {message}")
                problem = TransientAwsError(f"AWS {service} {operation} temporarily failed: {message}")
                if attempt:
                    raise problem
            self.deadline.pause(0.5)
        raise problem


def parallel(calls):
    # Each child subprocess has the same remaining global budget; no stale success is retained.
    with ThreadPoolExecutor(max_workers=min(8, len(calls))) as executor:
        futures = {key: executor.submit(call) for key, call in calls.items()}
        values = {}
        errors = []
        for key, future in futures.items():
            try:
                values[key] = future.result()
            except Exception as error:
                errors.append(error)
        # An unrelated transient failure must not hide a permission/schema failure in the same poll.
        if errors:
            fatal = next((error for error in errors if not isinstance(error, TransientAwsError)), None)
            raise fatal or errors[0]
        return values


def records(payload, key):
    value = payload.get(key)
    if not isinstance(value, list) or any(not isinstance(item, dict) for item in value):
        raise MonitorError(f"Malformed AWS response: {key} must be a list of objects")
    return value


def required_text(value, label):
    if not isinstance(value, str) or not value:
        raise MonitorError(f"Missing or invalid {label}")
    return value


def environment_details(aws, environment_id, environment_name, application_name):
    response = aws.call("elasticbeanstalk", "describe-environments", "--environment-ids", environment_id, "--no-include-deleted")
    environments = records(response, "Environments")
    if len(environments) != 1:
        raise MonitorError(f"Expected exactly one active environment for {environment_id}")
    environment = environments[0]
    if (
        environment.get("EnvironmentId") != environment_id
        or environment.get("EnvironmentName") != environment_name
        or environment.get("ApplicationName") != application_name
    ):
        raise MonitorError("Elastic Beanstalk environment ID/name/application identity changed")
    required_text(environment.get("Status"), "environment Status")
    if not isinstance(environment.get("AbortableOperationInProgress"), bool):
        raise MonitorError("Missing environment AbortableOperationInProgress")
    return environment


def environment_resources(aws, environment_id, environment_name):
    payload = aws.call("elasticbeanstalk", "describe-environment-resources", "--environment-id", environment_id)
    resources = payload.get("EnvironmentResources")
    if not isinstance(resources, dict) or resources.get("EnvironmentName") != environment_name:
        raise MonitorError("Elastic Beanstalk resource identity changed or is missing")
    resource_id = resources.get("EnvironmentId")
    if resource_id is not None and resource_id != environment_id:
        raise MonitorError("Elastic Beanstalk resource environment ID changed")
    return resources


def resource_names(resources, key):
    names = tuple(sorted(required_text(item.get("Name"), f"{key} Name") for item in records(resources, key)))
    if not names or len(set(names)) != len(names):
        raise MonitorError(f"Expected nonempty distinct {key}")
    return names


def asg_details(aws, names):
    groups = records(aws.call("autoscaling", "describe-auto-scaling-groups", "--auto-scaling-group-names", *names), "AutoScalingGroups")
    if {group.get("AutoScalingGroupName") for group in groups} != set(names) or len(groups) != len(names):
        raise MonitorError("Auto Scaling groups are missing or do not match the environment")
    for group in groups:
        desired = group.get("DesiredCapacity")
        if type(desired) is not int or desired < 1:
            raise MonitorError("Auto Scaling DesiredCapacity must be a positive integer")
        records(group, "Instances")
        arns = group.get("TargetGroupARNs")
        if not isinstance(arns, list) or not arns or any(not isinstance(arn, str) or not arn for arn in arns):
            raise MonitorError("Expected ALB TargetGroupARNs on the environment Auto Scaling groups")
    return groups


def forward_groups(actions):
    if not isinstance(actions, list) or any(not isinstance(action, dict) for action in actions):
        raise MonitorError("Malformed listener rule Actions")
    groups = set()
    for action in actions:
        if action.get("Type") != "forward":
            continue
        configuration = action.get("ForwardConfig")
        if configuration is not None:
            if not isinstance(configuration, dict):
                raise MonitorError("Malformed ForwardConfig")
            sticky = False
            if "TargetGroupStickinessConfig" in configuration:
                stickiness = configuration["TargetGroupStickinessConfig"]
                if not isinstance(stickiness, dict) or not isinstance(stickiness.get("Enabled"), bool):
                    raise MonitorError("Malformed forward target group stickiness configuration")
                sticky = stickiness["Enabled"]
            for group in records(configuration, "TargetGroups"):
                weight = group.get("Weight", 1)
                if type(weight) is not int or weight < 0:
                    raise MonitorError("Malformed forward target group Weight")
                # Existing AWSALBTG cookies still route to their group after its weight becomes zero.
                if weight > 0 or sticky:
                    groups.add(required_text(group.get("TargetGroupArn"), "forward TargetGroupArn"))
        elif action.get("TargetGroupArn"):
            groups.add(required_text(action["TargetGroupArn"], "forward TargetGroupArn"))
        else:
            raise MonitorError("Forward action has no target group")
    return groups


@dataclass(frozen=True)
class Topology:
    asg_names: tuple
    lb_names: tuple
    target_groups: tuple
    asg_target_groups: tuple


def discover_topology(aws, environment_id, environment_name):
    resources = environment_resources(aws, environment_id, environment_name)
    asg_names = resource_names(resources, "AutoScalingGroups")
    lb_names = resource_names(resources, "LoadBalancers")
    # EB's Name field contains an ARN for ALBs, while older resource responses can contain a name.
    lookups = {
        "--names": ("LoadBalancerName", tuple(name for name in lb_names if not name.startswith("arn:"))),
        "--load-balancer-arns": ("LoadBalancerArn", tuple(name for name in lb_names if name.startswith("arn:"))),
    }
    calls = {"asgs": lambda: asg_details(aws, asg_names)}
    calls.update({
        option: lambda option=option, identifiers=identifiers: aws.call("elbv2", "describe-load-balancers", option, *identifiers)
        for option, (_, identifiers) in lookups.items() if identifiers
    })
    responses = parallel(calls)
    lbs = []
    for option, (field, identifiers) in lookups.items():
        if not identifiers:
            continue
        items = records(responses[option], "LoadBalancers")
        if {lb.get(field) for lb in items} != set(identifiers) or len(items) != len(identifiers):
            raise MonitorError("Environment load balancers are missing or do not match the environment")
        for lb in items:
            required_text(lb.get("LoadBalancerName"), "LoadBalancerName")
            required_text(lb.get("LoadBalancerArn"), "LoadBalancerArn")
        lbs.extend(items)
    if len({lb["LoadBalancerArn"] for lb in lbs}) != len(lbs):
        raise MonitorError("Duplicate environment load balancers")
    if any(lb.get("Type") != "application" for lb in lbs):
        raise MonitorError("Deployment monitor requires an Application Load Balancer")
    listeners = parallel({
        lb["LoadBalancerName"]: lambda lb=lb: aws.call("elbv2", "describe-listeners", "--load-balancer-arn", required_text(lb.get("LoadBalancerArn"), "LoadBalancerArn"))
        for lb in lbs
    })
    listener_arns = set()
    for payload in listeners.values():
        items = records(payload, "Listeners")
        if not items:
            raise MonitorError("Environment ALB has no listeners")
        listener_arns.update(required_text(listener.get("ListenerArn"), "ListenerArn") for listener in items)
    rules = parallel({
        arn: lambda arn=arn: aws.call("elbv2", "describe-rules", "--listener-arn", arn)
        for arn in listener_arns
    })
    referenced = set()
    for payload in rules.values():
        items = records(payload, "Rules")
        if not items:
            raise MonitorError("Environment ALB listener has no rules")
        for rule in items:
            referenced.update(forward_groups(rule.get("Actions")))
    owned = {arn for group in responses["asgs"] for arn in group["TargetGroupARNs"]}
    if not referenced & owned:
        raise MonitorError("No environment-owned target group is used by an ALB listener")
    # Verify every routed group, including weighted and non-default rules. Silently ignoring an
    # unowned routed group could let a default rule continue serving an old application.
    # A shared ALB with unrelated targets fails closed; its rule ownership needs a separate policy.
    return Topology(asg_names, lb_names, tuple(sorted(referenced)), tuple(sorted(owned)))


def collect_snapshot(aws, topology, environment_id, environment_name, application_name):
    calls = {
        "environment": lambda: environment_details(aws, environment_id, environment_name, application_name),
        "resources": lambda: environment_resources(aws, environment_id, environment_name),
        "asgs": lambda: asg_details(aws, topology.asg_names),
        "health": lambda: aws.call("elasticbeanstalk", "describe-instances-health", "--environment-id", environment_id, "--attribute-names", "HealthStatus", "Deployment"),
    }
    calls.update({arn: lambda arn=arn: aws.call("elbv2", "describe-target-health", "--target-group-arn", arn) for arn in topology.target_groups})
    response = parallel(calls)
    resources = response["resources"]
    if resource_names(resources, "AutoScalingGroups") != topology.asg_names or resource_names(resources, "LoadBalancers") != topology.lb_names:
        return None
    owned = {arn for group in response["asgs"] for arn in group["TargetGroupARNs"]}
    if tuple(sorted(owned)) != topology.asg_target_groups:
        return None
    targets = {arn: records(response[arn], "TargetHealthDescriptions") for arn in topology.target_groups}
    health = records(response["health"], "InstanceHealthList")
    for descriptions in targets.values():
        for description in descriptions:
            target = description.get("Target")
            if not isinstance(target, dict):
                raise MonitorError("Malformed ALB Target")
            instance_id = required_text(target.get("Id"), "ALB Target Id")
            if not instance_id.startswith("i-"):
                raise MonitorError("Deployment monitor requires instance-type ALB targets")
            target_health = description.get("TargetHealth")
            if not isinstance(target_health, dict):
                raise MonitorError("Malformed ALB TargetHealth")
            required_text(target_health.get("State"), "ALB TargetHealth State")
    return {"environment": response["environment"], "asgs": response["asgs"], "targets": targets, "health": health}


def service_members(snapshot):
    members = {}
    for group in snapshot["asgs"]:
        for instance in group["Instances"]:
            instance_id = required_text(instance.get("InstanceId"), "ASG InstanceId")
            lifecycle = required_text(instance.get("LifecycleState"), "ASG LifecycleState")
            # Pending instances can still join the service; old Pending is not a retired instance.
            retired = lifecycle.startswith("Terminating") or lifecycle in ("Detached", "Detaching", "Standby", "EnteringStandby")
            if not retired:
                members[instance_id] = instance
    return members


def snapshot_summary(snapshot):
    groups = []
    for group in snapshot["asgs"]:
        instances = ",".join(f"{item.get('InstanceId', '?')}:{item.get('LifecycleState', '?')}/{item.get('HealthStatus', '?')}" for item in group["Instances"])
        groups.append(f"desired={group['DesiredCapacity']}[{instances}]")
    targets = []
    for arn, descriptions in snapshot["targets"].items():
        states = ",".join(f"{item['Target'].get('Id', '?')}:{(item.get('TargetHealth') or {}).get('State', '?')}" for item in descriptions)
        targets.append(f"{arn.rsplit(':', 1)[-1]}[{states}]")
    health = []
    for item in snapshot["health"]:
        deployment = item.get("Deployment") or {}
        if not isinstance(deployment, dict):
            raise MonitorError("Malformed EB Deployment")
        health.append(f"{item.get('InstanceId', '?')}:{item.get('HealthStatus', '?')}/{deployment.get('Status', '-')}/{str(deployment.get('VersionLabel', '-'))[:12]}")
    return f"ASG {' '.join(groups)} | ALB {' '.join(targets)} | EB {' '.join(health)}"


def evaluate(snapshot, version_label):
    environment = snapshot["environment"]
    if environment["Status"] != "Ready" or environment.get("VersionLabel") != version_label or environment["AbortableOperationInProgress"]:
        return False, "environment has not converged to Ready/requested version/no operation"
    members = service_members(snapshot)
    desired = sum(group["DesiredCapacity"] for group in snapshot["asgs"])
    if not members or len(members) != desired:
        return False, f"ASG service/pending count {len(members)} does not match desired capacity {desired}"
    for instance_id, instance in members.items():
        if instance["LifecycleState"] != "InService" or instance.get("HealthStatus") != "Healthy":
            return False, f"ASG instance {instance_id} is not InService/Healthy"
    for group in snapshot["asgs"]:
        count = sum(instance["InstanceId"] in members for instance in group["Instances"])
        if count != group["DesiredCapacity"]:
            return False, f"ASG {group['AutoScalingGroupName']} service count differs from desired capacity"
    active = set(members)
    for descriptions in snapshot["targets"].values():
        healthy = set()
        for description in descriptions:
            instance_id = description["Target"]["Id"]
            target_health = description.get("TargetHealth")
            if not isinstance(target_health, dict):
                raise MonitorError("Malformed ALB TargetHealth")
            state = required_text(target_health.get("State"), "ALB TargetHealth State")
            # Draining/unused outside the ASG service set cannot receive new requests. Their
            # displayed draining tail is not a new-traffic gate; old-process shutdown is separate.
            if instance_id not in members and state in ("draining", "unused"):
                continue
            active.add(instance_id)
            if state != "healthy":
                return False, f"ALB target {instance_id} is {state}"
            healthy.add(instance_id)
        if healthy != set(members):
            return False, "ALB healthy target set differs from the complete ASG service set"
    by_id = {}
    for instance in snapshot["health"]:
        instance_id = required_text(instance.get("InstanceId"), "EB health InstanceId")
        if instance_id in by_id:
            raise MonitorError("Duplicate EB instance health records")
        by_id[instance_id] = instance
    for instance_id in active:
        instance = by_id.get(instance_id, {})
        deployment = instance.get("Deployment") or {}
        if not isinstance(deployment, dict):
            raise MonitorError("Malformed EB Deployment")
        if deployment.get("VersionLabel") != version_label or deployment.get("Status") != "Deployed" or instance.get("HealthStatus") != "Ok":
            return False, f"EB instance {instance_id} lacks requested version/Deployed/Ok"
    return True, f"all {len(active)} service targets are requested version/Deployed/Ok and ALB healthy"


def write_target_environment(environment, environment_id, github_env=None):
    if environment.get("EnvironmentId") != environment_id:
        raise MonitorError("Environment ID changed before publishing the target CNAME")
    cname = required_text(environment.get("CNAME"), "environment CNAME")
    label = r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"
    if len(cname) > 253 or not re.fullmatch(rf"{label}(?:\.{label})+\.?", cname):
        raise MonitorError("Environment CNAME is not a hostname")
    values = f"EB_ENVIRONMENT_ID={environment_id}\nTARGET_BASE_URL=http://{cname}\n"
    if github_env:
        try:
            with Path(github_env).open("a", encoding="utf-8") as output:
                output.write(values)
        except OSError as error:
            raise MonitorError(f"Cannot publish the target CNAME to GITHUB_ENV: {error}") from error
    return cname


def validate_before_update(aws, environment_id, environment_name, application_name, github_env=None):
    environment = environment_details(aws, environment_id, environment_name, application_name)
    if environment["Status"] != "Ready" or environment["AbortableOperationInProgress"]:
        raise MonitorError("Environment is not Ready or another operation is in progress")
    topology = discover_topology(aws, environment_id, environment_name)
    snapshot = collect_snapshot(aws, topology, environment_id, environment_name, application_name)
    aws.deadline.remaining()
    if snapshot is None:
        raise MonitorError("Environment resources changed during preflight; retry validation before updating")
    current = snapshot["environment"]
    if current["Status"] != "Ready" or current["AbortableOperationInProgress"]:
        raise MonitorError("Environment operation started during preflight")
    cname = write_target_environment(current, environment_id, github_env)
    print(f"Validated {environment_name} ({environment_id}); target=http://{cname}")


def wait_for_deployment(aws, environment_id, environment_name, application_name, version_label, cadence=5.0, grace=20.0, log=print, github_env=None):
    start = aws.deadline.clock()
    topology = None
    attempt = 0
    while True:
        poll_start = aws.deadline.clock()
        aws.deadline.remaining()
        attempt += 1
        try:
            if topology is None:
                topology = discover_topology(aws, environment_id, environment_name)
            snapshot = collect_snapshot(aws, topology, environment_id, environment_name, application_name)
            aws.deadline.remaining()
            if snapshot is None:
                topology = None
                log(f"[{attempt}] resource membership changed; discard snapshot and rediscover")
            else:
                environment = snapshot["environment"]
                status = environment["Status"]
                version = environment.get("VersionLabel")
                if status in ("Aborting", "Terminating", "Terminated"):
                    raise MonitorError(f"Environment is {status}; deployment has not succeeded")
                if status == "Ready" and version != version_label and aws.deadline.clock() - start >= grace:
                    raise MonitorError("Environment is Ready with a different version; inspect events and every instance before recovery")
                succeeded, reason = evaluate(snapshot, version_label)
                log(f"[{attempt}] status={status} version={version} env-health={environment.get('HealthStatus', '-')} | {snapshot_summary(snapshot)} | {reason}")
                if succeeded:
                    # Discovery and membership are refreshed before accepting success. A scale-out,
                    # listener change or replaced resource cannot pass using an earlier healthy set.
                    fresh_topology = discover_topology(aws, environment_id, environment_name)
                    fresh = collect_snapshot(aws, fresh_topology, environment_id, environment_name, application_name)
                    aws.deadline.remaining()
                    if fresh is not None:
                        confirmed, reason = evaluate(fresh, version_label)
                        if confirmed and fresh_topology == topology and set(service_members(fresh)) == set(service_members(snapshot)):
                            cname = write_target_environment(fresh["environment"], environment_id, github_env)
                            aws.deadline.remaining()
                            log(f"Deployment converged: {reason}")
                            log(f"Verified current target: http://{cname}")
                            return
                    topology = fresh_topology
                    log(f"[{attempt}] final membership/health changed; continue with a fresh snapshot")
        except TransientAwsError as error:
            # All values from the failed poll are discarded, including formerly healthy values.
            topology = None
            log(f"[{attempt}] {error}; retry with a new snapshot within the global deadline")
        elapsed = aws.deadline.clock() - poll_start
        if elapsed < cadence:
            aws.deadline.pause(cadence - elapsed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("validate-before-update", "wait"))
    parser.add_argument("--environment-id", default=os.environ.get("EB_ENVIRONMENT_ID"))
    parser.add_argument("--environment-name", default=os.environ.get("EB_ENVIRONMENT_NAME"))
    parser.add_argument("--application-name", default=os.environ.get("EB_APPLICATION_NAME"))
    parser.add_argument("--version-label", default=os.environ.get("VERSION_LABEL"))
    parser.add_argument("--timeout-seconds", type=float, default=900.0)
    parser.add_argument("--poll-seconds", type=float, default=5.0)
    parser.add_argument("--stale-ready-grace-seconds", type=float, default=20.0)
    parser.add_argument("--github-env", default=os.environ.get("GITHUB_ENV"))
    args = parser.parse_args()
    for name in ("environment_id", "environment_name", "application_name"):
        if not getattr(args, name):
            parser.error(f"--{name.replace('_', '-')} is required")
    if args.command == "wait" and not args.version_label:
        parser.error("--version-label is required for wait")
    if not all(math.isfinite(value) for value in (args.timeout_seconds, args.poll_seconds, args.stale_ready_grace_seconds)) or args.timeout_seconds <= 0 or args.poll_seconds <= 0 or args.stale_ready_grace_seconds < 0:
        parser.error("timeout/poll must be positive and grace must be nonnegative")
    aws = AwsCli(Deadline(args.timeout_seconds))
    try:
        if args.command == "validate-before-update":
            validate_before_update(aws, args.environment_id, args.environment_name, args.application_name, args.github_env)
        else:
            wait_for_deployment(aws, args.environment_id, args.environment_name, args.application_name, args.version_label, args.poll_seconds, args.stale_ready_grace_seconds, github_env=args.github_env)
    except MonitorError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
