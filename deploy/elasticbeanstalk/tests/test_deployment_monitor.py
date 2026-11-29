"""배포 판정과 장애 시간 예산을 AWS 연결 없이 검증한다."""

import copy
from contextlib import redirect_stderr
import importlib.util
import io
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch


SPEC = importlib.util.spec_from_file_location("deployment_monitor", Path(__file__).resolve().parents[1] / "deployment_monitor.py")
monitor = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = monitor
SPEC.loader.exec_module(monitor)

VERSION = "new-version"
ENVIRONMENT_ID = "e-example"
ENVIRONMENT_NAME = "landy-prod"
APPLICATION = "landy"
TG = "arn:aws:elasticloadbalancing:region:account:targetgroup/landy/1"
TOPOLOGY = monitor.Topology(("asg",), ("alb",), (TG,), (TG,))


class Clock:
    def __init__(self):
        self.now = 0.0

    def __call__(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


def environment(**changes):
    result = {
        "EnvironmentId": ENVIRONMENT_ID, "EnvironmentName": ENVIRONMENT_NAME,
        "ApplicationName": APPLICATION, "Status": "Ready", "VersionLabel": VERSION,
        "AbortableOperationInProgress": False, "CNAME": "landy-prod.example.com",
        "HealthStatus": "Degraded",
    }
    result.update(changes)
    return result


def asg_instance(instance_id, lifecycle="InService", health="Healthy"):
    return {"InstanceId": instance_id, "LifecycleState": lifecycle, "HealthStatus": health}


def eb_health(instance_id, health="Ok", version=VERSION, deployment="Deployed"):
    return {"InstanceId": instance_id, "HealthStatus": health, "Deployment": {"VersionLabel": version, "Status": deployment}}


def target(instance_id, state="healthy"):
    return {"Target": {"Id": instance_id, "Port": 80}, "TargetHealth": {"State": state}}


def snapshot(count=1):
    ids = [f"i-new{index}" for index in range(count)]
    return {
        "environment": environment(),
        "asgs": [{"AutoScalingGroupName": "asg", "DesiredCapacity": count, "TargetGroupARNs": [TG], "Instances": [asg_instance(instance_id) for instance_id in ids]}],
        "targets": {TG: [target(instance_id) for instance_id in ids]},
        "health": [eb_health(instance_id) for instance_id in ids],
    }


class CompletionTests(unittest.TestCase):
    def assertBlocked(self, value):
        self.assertFalse(monitor.evaluate(value, VERSION)[0])

    def test_all_current_targets_healthy_with_degraded_environment_is_allowed(self):
        self.assertTrue(monitor.evaluate(snapshot(2), VERSION)[0])

    def test_retired_severe_health_record_is_ignored(self):
        value = snapshot()
        value["health"].append(eb_health("i-retired", "Severe", "old-version"))
        self.assertTrue(monitor.evaluate(value, VERSION)[0])

    def test_retiring_old_draining_tail_does_not_delay_new_traffic_completion(self):
        value = snapshot()
        value["asgs"][0]["Instances"].append(asg_instance("i-old", "Terminating:Wait", "Unhealthy"))
        value["targets"][TG].append(target("i-old", "draining"))
        value["health"].append(eb_health("i-old", "Severe", "old-version"))
        self.assertTrue(monitor.evaluate(value, VERSION)[0])

    def test_removed_old_draining_or_unused_tail_is_allowed(self):
        for state in ("draining", "unused"):
            with self.subTest(state=state):
                value = snapshot()
                value["targets"][TG].append(target("i-old", state))
                self.assertTrue(monitor.evaluate(value, VERSION)[0])

    def test_active_old_version_is_blocked(self):
        value = snapshot(2)
        value["health"][1] = eb_health("i-new1", version="old-version")
        self.assertBlocked(value)

    def test_old_pending_is_not_retired(self):
        value = snapshot(2)
        value["asgs"][0]["Instances"][1] = asg_instance("i-new1", "Pending:Wait")
        value["health"][1] = eb_health("i-new1", "Pending", "old-version")
        self.assertBlocked(value)

    def test_one_good_new_does_not_hide_other_non_ok_health(self):
        for status in ("Warning", "Pending", "Unknown", "Info", "Degraded", "Severe", "Suspended", None):
            with self.subTest(status=status):
                value = snapshot(2)
                value["health"][1]["HealthStatus"] = status
                self.assertBlocked(value)

    def test_missing_failed_or_in_progress_deployment_is_blocked(self):
        for deployment in (None, {}, {"VersionLabel": None, "Status": "Deployed"}, {"VersionLabel": VERSION, "Status": "Failed"}, {"VersionLabel": VERSION, "Status": "In Progress"}):
            with self.subTest(deployment=deployment):
                value = snapshot(2)
                value["health"][1]["Deployment"] = deployment
                self.assertBlocked(value)

    def test_current_instance_with_missing_eb_record_is_blocked(self):
        value = snapshot(2)
        value["health"].pop()
        self.assertBlocked(value)

    def test_asg_unhealthy_or_insufficient_desired_capacity_is_blocked(self):
        value = snapshot()
        value["asgs"][0]["DesiredCapacity"] = 2
        self.assertBlocked(value)
        value = snapshot()
        value["asgs"][0]["Instances"][0]["HealthStatus"] = "Unhealthy"
        self.assertBlocked(value)

    def test_each_asg_must_meet_its_own_desired_capacity(self):
        value = snapshot(3)
        instances = value["asgs"][0]["Instances"]
        value["asgs"] = [
            {"AutoScalingGroupName": "asg", "DesiredCapacity": 2, "Instances": instances[:1]},
            {"AutoScalingGroupName": "other", "DesiredCapacity": 1, "Instances": instances[1:]},
        ]
        self.assertBlocked(value)

    def test_current_asg_draining_unhealthy_initial_or_missing_target_is_blocked(self):
        for state in ("draining", "unhealthy", "initial", "unused", "unavailable"):
            with self.subTest(state=state):
                value = snapshot()
                value["targets"][TG][0]["TargetHealth"]["State"] = state
                self.assertBlocked(value)
        value = snapshot()
        value["targets"][TG] = []
        self.assertBlocked(value)

    def test_non_asg_old_active_target_blocks_even_if_other_targets_are_good(self):
        for state in ("healthy", "unhealthy", "initial", "unavailable"):
            with self.subTest(state=state):
                value = snapshot()
                value["targets"][TG].append(target("i-old", state))
                value["health"].append(eb_health("i-old", version="old-version"))
                self.assertBlocked(value)

    def test_every_routed_target_group_is_required(self):
        value = snapshot()
        value["targets"]["another-group"] = [target("i-old")]
        self.assertBlocked(value)

    def test_environment_state_and_operation_are_required(self):
        for changes in ({"Status": "Updating"}, {"VersionLabel": "old-version"}, {"AbortableOperationInProgress": True}):
            with self.subTest(changes=changes):
                value = snapshot()
                value["environment"].update(changes)
                self.assertBlocked(value)


class AwsClientTests(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.deadline = monitor.Deadline(900, self.clock, self.clock.sleep)

    def test_cli_timeouts_and_retry_configuration_are_explicit(self):
        run = Mock(return_value=subprocess.CompletedProcess([], 0, '{"ok": true}', ""))
        client = monitor.AwsCli(self.deadline, run)
        self.assertEqual(client.call("elasticbeanstalk", "describe-environments"), {"ok": True})
        args, kwargs = run.call_args
        self.assertIn("--cli-connect-timeout", args[0])
        self.assertEqual(args[0][-4:], ["--cli-connect-timeout", "3", "--cli-read-timeout", "10"])
        self.assertEqual(kwargs["env"]["AWS_MAX_ATTEMPTS"], "2")
        self.assertEqual(kwargs["env"]["AWS_RETRY_MODE"], "standard")
        self.assertEqual(kwargs["timeout"], 30)

    def test_throttle_then_success_is_retried_within_budget(self):
        run = Mock(side_effect=[subprocess.CompletedProcess([], 254, "", "ThrottlingException"), subprocess.CompletedProcess([], 0, "{}", "")])
        client = monitor.AwsCli(self.deadline, run)
        self.assertEqual(client.call("elbv2", "describe-target-health"), {})
        self.assertEqual(run.call_count, 2)
        self.assertEqual(self.clock.now, 0.5)

    def test_timeout_retries_are_limited(self):
        run = Mock(side_effect=subprocess.TimeoutExpired(["aws"], 30))
        with self.assertRaises(monitor.TransientAwsError):
            monitor.AwsCli(self.deadline, run).call("elbv2", "describe-target-health")
        self.assertEqual(run.call_count, 2)

    def test_denied_and_invalid_target_are_fatal_without_retries(self):
        for message in ("AccessDenied: unauthorized", "InvalidEnvironmentId", "ValidationError", "ResourceNotFound"):
            with self.subTest(message=message):
                run = Mock(return_value=subprocess.CompletedProcess([], 254, "", message))
                with self.assertRaises(monitor.MonitorError) as error:
                    monitor.AwsCli(self.deadline, run).call("elbv2", "describe-target-health")
                self.assertNotIsInstance(error.exception, monitor.TransientAwsError)
                self.assertEqual(run.call_count, 1)

    def test_invalid_json_is_fatal_without_retries(self):
        run = Mock(return_value=subprocess.CompletedProcess([], 0, "not-json", ""))
        with self.assertRaisesRegex(monitor.MonitorError, "invalid JSON"):
            monitor.AwsCli(self.deadline, run).call("elasticbeanstalk", "describe-environments")
        self.assertEqual(run.call_count, 1)

    def test_incomplete_paginated_response_is_fatal(self):
        for token in ("NextToken", "NextMarker"):
            with self.subTest(token=token):
                run = Mock(return_value=subprocess.CompletedProcess([], 0, '{"' + token + '": "more-data", "InstanceHealthList": []}', ""))
                with self.assertRaisesRegex(monitor.MonitorError, "incomplete paginated snapshot"):
                    monitor.AwsCli(self.deadline, run).call("elasticbeanstalk", "describe-instances-health")
                self.assertEqual(run.call_count, 1)

    def test_subprocess_is_capped_by_remaining_global_budget(self):
        self.clock.now = 898
        def run(*args, **kwargs):
            self.assertEqual(kwargs["timeout"], 2)
            self.clock.now += kwargs["timeout"]
            raise subprocess.TimeoutExpired(args[0], kwargs["timeout"])
        with self.assertRaises(monitor.DeadlineExceeded):
            monitor.AwsCli(self.deadline, run).call("elasticbeanstalk", "describe-environments")
        self.assertEqual(self.clock.now, 900)

    def test_success_returned_after_deadline_is_not_accepted(self):
        def run(*args, **kwargs):
            self.clock.now = 901
            return subprocess.CompletedProcess([], 0, "{}", "")
        with self.assertRaises(monitor.DeadlineExceeded):
            monitor.AwsCli(self.deadline, run).call("elasticbeanstalk", "describe-environments")

    def test_transient_failure_does_not_hide_parallel_permission_failure(self):
        def transient():
            raise monitor.TransientAwsError("temporary timeout")
        def fatal():
            raise monitor.MonitorError("AccessDenied")
        with self.assertRaisesRegex(monitor.MonitorError, "AccessDenied") as error:
            monitor.parallel({"first": transient, "second": fatal})
        self.assertNotIsInstance(error.exception, monitor.TransientAwsError)


class DiscoveryTests(unittest.TestCase):
    def discover_load_balancer_resources(self, identifiers, query_results):
        resources = {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "asg"}], "LoadBalancers": [{"Name": identifier} for identifier in identifiers]}
        aws = Mock()

        def response(service, operation, *arguments):
            if operation == "describe-load-balancers":
                return {"LoadBalancers": query_results[arguments[0]]}
            if operation == "describe-listeners":
                return {"Listeners": [{"ListenerArn": arguments[1] + "/listener"}]}
            if operation == "describe-rules":
                return {"Rules": [{"Actions": [{"Type": "forward", "TargetGroupArn": TG}]}]}
            raise AssertionError(f"Unexpected AWS operation: {operation}")

        aws.call.side_effect = response
        with patch.object(monitor, "environment_resources", return_value=resources), patch.object(monitor, "asg_details", return_value=snapshot()["asgs"]):
            topology = monitor.discover_topology(aws, ENVIRONMENT_ID, ENVIRONMENT_NAME)
        return topology, aws

    def test_eb_alb_arn_in_name_field_uses_arn_lookup(self):
        arn = "arn:aws:elasticloadbalancing:ap-northeast-2:123456789012:loadbalancer/app/awseb--AWSEB-example/6d25c635be360c53"
        lb = {"LoadBalancerName": "awseb--AWSEB-example", "LoadBalancerArn": arn, "Type": "application"}
        topology, aws = self.discover_load_balancer_resources((arn,), {"--load-balancer-arns": [lb]})
        self.assertEqual(topology.lb_names, (arn,))
        aws.call.assert_any_call("elbv2", "describe-load-balancers", "--load-balancer-arns", arn)
        aws.call.assert_any_call("elbv2", "describe-listeners", "--load-balancer-arn", arn)

    def test_load_balancer_names_and_arns_are_queried_separately(self):
        arn = "arn:aws:elasticloadbalancing:ap-northeast-2:123456789012:loadbalancer/app/other/1234567890123456"
        results = {
            "--names": [{"LoadBalancerName": "alb", "LoadBalancerArn": "alb-arn", "Type": "application"}],
            "--load-balancer-arns": [{"LoadBalancerName": "other", "LoadBalancerArn": arn, "Type": "application"}],
        }
        topology, aws = self.discover_load_balancer_resources(("alb", arn), results)
        self.assertEqual(set(topology.lb_names), {"alb", arn})
        aws.call.assert_any_call("elbv2", "describe-load-balancers", "--names", "alb")
        aws.call.assert_any_call("elbv2", "describe-load-balancers", "--load-balancer-arns", arn)

    def test_missing_or_mismatched_load_balancer_is_fatal_for_each_identifier_type(self):
        arn = "arn:aws:elasticloadbalancing:ap-northeast-2:123456789012:loadbalancer/app/alb/1234567890123456"
        for identifier, option in (("alb", "--names"), (arn, "--load-balancer-arns")):
            for records in ([], [{"LoadBalancerName": "other", "LoadBalancerArn": "other-arn", "Type": "application"}]):
                with self.subTest(identifier=identifier, records=records):
                    with self.assertRaisesRegex(monitor.MonitorError, "missing or do not match"):
                        self.discover_load_balancer_resources((identifier,), {option: records})

    def test_name_and_arn_aliases_of_same_load_balancer_are_fatal(self):
        arn = "arn:aws:elasticloadbalancing:ap-northeast-2:123456789012:loadbalancer/app/alb/1234567890123456"
        lb = {"LoadBalancerName": "alb", "LoadBalancerArn": arn, "Type": "application"}
        with self.assertRaisesRegex(monitor.MonitorError, "Duplicate environment load balancers"):
            self.discover_load_balancer_resources(("alb", arn), {"--names": [lb], "--load-balancer-arns": [lb]})

    def test_weighted_and_nondefault_routed_groups_are_discovered(self):
        other_tg = "other-target-group"
        zero_tg = "zero-weight-target-group"
        responses = {
            "describe-environment-resources": {"EnvironmentResources": {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "asg"}], "LoadBalancers": [{"Name": "alb"}]}},
            "describe-auto-scaling-groups": {"AutoScalingGroups": [{"AutoScalingGroupName": "asg", "DesiredCapacity": 1, "Instances": [], "TargetGroupARNs": [TG]}]},
            "describe-load-balancers": {"LoadBalancers": [{"LoadBalancerName": "alb", "LoadBalancerArn": "alb-arn", "Type": "application"}]},
            "describe-listeners": {"Listeners": [{"ListenerArn": "listener-arn"}]},
            "describe-rules": {"Rules": [
                {"IsDefault": True, "Actions": [{"Type": "forward", "TargetGroupArn": TG}]},
                {"IsDefault": False, "Actions": [{"Type": "forward", "ForwardConfig": {"TargetGroups": [{"TargetGroupArn": other_tg, "Weight": 10}, {"TargetGroupArn": zero_tg, "Weight": 0}]}}]},
            ]},
        }
        aws = Mock()
        aws.call.side_effect = lambda service, operation, *arguments: responses[operation]
        topology = monitor.discover_topology(aws, ENVIRONMENT_ID, ENVIRONMENT_NAME)
        self.assertEqual(set(topology.target_groups), {TG, other_tg})
        self.assertNotIn(zero_tg, topology.target_groups)

    def test_zero_weight_configuration_overrides_duplicate_single_group_attribute(self):
        self.assertEqual(monitor.forward_groups([{"Type": "forward", "TargetGroupArn": TG, "ForwardConfig": {"TargetGroups": [{"TargetGroupArn": TG, "Weight": 0}]}}]), set())

    def test_sticky_zero_weight_old_group_blocks_completion(self):
        old_tg = "old-target-group"
        resources = {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "asg"}], "LoadBalancers": [{"Name": "alb"}]}
        groups = snapshot()["asgs"]
        for sticky in (False, True):
            with self.subTest(sticky=sticky):
                responses = {
                    "describe-load-balancers": {"LoadBalancers": [{"LoadBalancerName": "alb", "LoadBalancerArn": "alb-arn", "Type": "application"}]},
                    "describe-listeners": {"Listeners": [{"ListenerArn": "listener-arn"}]},
                    "describe-rules": {"Rules": [{"IsDefault": True, "Actions": [{"Type": "forward", "ForwardConfig": {
                        "TargetGroups": [{"TargetGroupArn": TG, "Weight": 100}, {"TargetGroupArn": old_tg, "Weight": 0}],
                        "TargetGroupStickinessConfig": {"Enabled": sticky, "DurationSeconds": 300},
                    }}]}]},
                }
                aws = Mock()
                aws.call.side_effect = lambda service, operation, *arguments: responses[operation]
                with patch.object(monitor, "environment_resources", return_value=resources), patch.object(monitor, "asg_details", return_value=groups):
                    topology = monitor.discover_topology(aws, ENVIRONMENT_ID, ENVIRONMENT_NAME)
                self.assertEqual(set(topology.target_groups), {TG, old_tg} if sticky else {TG})
                value = snapshot()
                all_targets = {TG: value["targets"][TG], old_tg: [target("i-old")]}
                value["targets"] = {arn: all_targets[arn] for arn in topology.target_groups}
                value["health"].append(eb_health("i-old", version="old-version"))
                # The old healthy target still receives requests from existing sticky cookies.
                self.assertEqual(monitor.evaluate(value, VERSION)[0], not sticky)

    def test_malformed_forward_stickiness_configuration_is_fatal(self):
        for stickiness in (None, [], "enabled", {}, {"Enabled": None}, {"Enabled": "true"}, {"Enabled": 1}):
            with self.subTest(stickiness=stickiness):
                action = {"Type": "forward", "ForwardConfig": {
                    "TargetGroups": [{"TargetGroupArn": TG, "Weight": 0}],
                    "TargetGroupStickinessConfig": stickiness,
                }}
                with self.assertRaisesRegex(monitor.MonitorError, "stickiness configuration"):
                    monitor.forward_groups([action])

    def test_environment_identity_mismatch_is_fatal(self):
        for field in ("EnvironmentId", "EnvironmentName", "ApplicationName"):
            with self.subTest(field=field):
                aws = Mock()
                aws.call.return_value = {"Environments": [environment(**{field: "wrong"})]}
                with self.assertRaisesRegex(monitor.MonitorError, "identity changed"):
                    monitor.environment_details(aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION)

    def test_empty_or_missing_asg_payload_is_fatal(self):
        for payload in ({"AutoScalingGroups": []}, {}, {"AutoScalingGroups": None}):
            with self.subTest(payload=payload):
                aws = Mock()
                aws.call.return_value = payload
                with self.assertRaises(monitor.MonitorError):
                    monitor.asg_details(aws, ("asg",))

    def test_empty_listener_or_rules_is_fatal(self):
        resources = {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "asg"}], "LoadBalancers": [{"Name": "alb"}]}
        groups = [{"AutoScalingGroupName": "asg", "DesiredCapacity": 1, "Instances": [], "TargetGroupARNs": [TG]}]
        for empty_operation in ("describe-listeners", "describe-rules"):
            with self.subTest(empty_operation=empty_operation):
                responses = {
                    "describe-load-balancers": {"LoadBalancers": [{"LoadBalancerName": "alb", "LoadBalancerArn": "alb-arn", "Type": "application"}]},
                    "describe-listeners": {"Listeners": [] if empty_operation == "describe-listeners" else [{"ListenerArn": "listener-arn"}]},
                    "describe-rules": {"Rules": []},
                }
                aws = Mock()
                aws.call.side_effect = lambda service, operation, *arguments: responses[operation]
                with patch.object(monitor, "environment_resources", return_value=resources), patch.object(monitor, "asg_details", return_value=groups):
                    with self.assertRaisesRegex(monitor.MonitorError, "no listeners|no rules"):
                        monitor.discover_topology(aws, ENVIRONMENT_ID, ENVIRONMENT_NAME)

    def test_snapshot_parallel_reads_use_environment_id_and_actual_target_groups(self):
        value = snapshot()
        responses = {
            "describe-environments": {"Environments": [value["environment"]]},
            "describe-environment-resources": {"EnvironmentResources": {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "asg"}], "LoadBalancers": [{"Name": "alb"}]}},
            "describe-auto-scaling-groups": {"AutoScalingGroups": value["asgs"]},
            "describe-instances-health": {"InstanceHealthList": value["health"]},
            "describe-target-health": {"TargetHealthDescriptions": value["targets"][TG]},
        }
        aws = Mock()
        aws.call.side_effect = lambda service, operation, *arguments: responses[operation]
        result = monitor.collect_snapshot(aws, TOPOLOGY, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION)
        self.assertTrue(monitor.evaluate(result, VERSION)[0])
        health_arguments = next(call.args for call in aws.call.call_args_list if call.args[1] == "describe-instances-health")
        self.assertEqual(health_arguments[2:4], ("--environment-id", ENVIRONMENT_ID))
        aws.call.assert_any_call("elbv2", "describe-target-health", "--target-group-arn", TG)

    def test_resource_set_changed_during_poll_discards_snapshot(self):
        value = snapshot()
        resources = {"EnvironmentName": ENVIRONMENT_NAME, "AutoScalingGroups": [{"Name": "replacement-asg"}], "LoadBalancers": [{"Name": "alb"}]}
        aws = Mock()
        aws.call.side_effect = lambda service, operation, *arguments: {"InstanceHealthList": value["health"]} if operation == "describe-instances-health" else {"TargetHealthDescriptions": value["targets"][TG]}
        with patch.object(monitor, "environment_details", return_value=value["environment"]), patch.object(monitor, "environment_resources", return_value=resources), patch.object(monitor, "asg_details", return_value=value["asgs"]):
            self.assertIsNone(monitor.collect_snapshot(aws, TOPOLOGY, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION))


class WaitTests(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.aws = Mock()
        self.aws.deadline = monitor.Deadline(900, self.clock, self.clock.sleep)

    def wait(self):
        monitor.wait_for_deployment(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION, VERSION, log=lambda message: None)

    def test_fresh_final_snapshot_confirms_success(self):
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY) as discovery, patch.object(monitor, "collect_snapshot", return_value=snapshot()) as collect:
            self.wait()
            self.assertEqual(discovery.call_count, 2)
            self.assertEqual(collect.call_count, 2)

    def test_changed_final_cname_is_written_from_the_success_snapshot(self):
        fresh = snapshot()
        fresh["environment"]["CNAME"] = "new-target.example.com"
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "github-env"
            with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=[snapshot(), fresh]):
                monitor.wait_for_deployment(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION, VERSION, log=lambda message: None, github_env=output)
            self.assertIn("TARGET_BASE_URL=http://new-target.example.com\n", output.read_text())
            self.assertNotIn("landy-prod.example.com", output.read_text())

    def test_invalid_final_cname_or_changed_environment_id_is_fatal(self):
        for changes in ({"CNAME": "https://wrong.example.com/path"}, {"CNAME": "host.example.com\nOTHER=value"}, {"CNAME": "bad..example.com"}, {"CNAME": ""}, {"EnvironmentId": "e-wrong"}):
            with self.subTest(changes=changes):
                fresh = snapshot()
                fresh["environment"].update(changes)
                with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=[snapshot(), fresh]):
                    with self.assertRaises(monitor.MonitorError):
                        self.wait()

    def test_target_environment_write_failure_cannot_report_success(self):
        logs = []
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", return_value=snapshot()):
                with self.assertRaisesRegex(monitor.MonitorError, "Cannot publish"):
                    monitor.wait_for_deployment(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION, VERSION, log=logs.append, github_env=directory)
        self.assertFalse(any("Deployment converged" in message for message in logs))

    def test_initial_stale_ready_old_version_gets_twenty_second_grace(self):
        old = snapshot()
        old["environment"]["VersionLabel"] = "old-version"
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=[old, old, snapshot(), snapshot()]):
            self.wait()
        self.assertEqual(self.clock.now, 10)

    def test_stale_ready_grace_applies_even_after_observing_updating(self):
        updating = snapshot()
        updating["environment"] = environment(Status="Updating", VersionLabel="old-version")
        old = copy.deepcopy(updating)
        old["environment"]["Status"] = "Ready"
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=[updating, old, snapshot(), snapshot()]):
            self.wait()
        self.assertEqual(self.clock.now, 10)

    def test_ready_wrong_version_after_grace_fails_without_claiming_rollback(self):
        old = snapshot()
        old["environment"]["VersionLabel"] = "old-version"
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", return_value=old):
            with self.assertRaisesRegex(monitor.MonitorError, "inspect events and every instance"):
                self.wait()
        self.assertEqual(self.clock.now, 20)

    def test_scaleout_between_candidate_and_final_snapshot_is_not_accepted(self):
        logs = []
        enlarged = snapshot(2)
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=[snapshot(), enlarged, enlarged, enlarged]) as collect:
            monitor.wait_for_deployment(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION, VERSION, log=logs.append)
        self.assertEqual(collect.call_count, 4)
        self.assertTrue(any("final membership/health changed" in message for message in logs))

    def test_transient_failure_discards_previous_snapshot_and_rediscovers(self):
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY) as discovery, patch.object(monitor, "collect_snapshot", side_effect=[snapshot(), monitor.TransientAwsError("temporary timeout"), snapshot(), snapshot()]) as collect:
            self.wait()
        self.assertEqual(collect.call_count, 4)
        self.assertEqual(discovery.call_count, 4)
        self.assertEqual(self.clock.now, 5)

    def test_no_snapshot_is_accepted_after_global_deadline(self):
        value = snapshot()
        value["environment"]["Status"] = "Updating"
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", return_value=value):
            with self.assertRaises(monitor.DeadlineExceeded):
                self.wait()
        self.assertEqual(self.clock.now, 900)

    def test_fatal_api_failure_is_not_converted_to_retry_or_success(self):
        with patch.object(monitor, "discover_topology", side_effect=monitor.MonitorError("AccessDenied")) as discovery:
            with self.assertRaisesRegex(monitor.MonitorError, "AccessDenied"):
                self.wait()
            self.assertEqual(discovery.call_count, 1)

    def test_five_second_cadence_subtracts_api_time(self):
        updating = snapshot()
        updating["environment"]["Status"] = "Updating"
        values = iter([updating, snapshot(), snapshot()])
        def collect(*arguments):
            self.clock.now += 2
            return next(values)
        with patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", side_effect=collect):
            self.wait()
        self.assertEqual(self.clock.now, 9)


class PreflightTests(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.aws = Mock()
        self.aws.deadline = monitor.Deadline(900, self.clock, self.clock.sleep)

    def test_existing_old_version_is_allowed_and_current_cname_is_written(self):
        value = snapshot()
        value["environment"].update(VersionLabel="existing-version", CNAME="refreshed.example.com")
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "github-env"
            with patch.object(monitor, "environment_details", return_value=environment(VersionLabel="existing-version")), patch.object(monitor, "discover_topology", return_value=TOPOLOGY) as discovery, patch.object(monitor, "collect_snapshot", return_value=value) as collect:
                monitor.validate_before_update(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION, output)
            self.assertEqual(discovery.call_count, 1)
            self.assertEqual(collect.call_count, 1)
            self.assertIn("TARGET_BASE_URL=http://refreshed.example.com\n", output.read_text())
            self.assertIn(f"EB_ENVIRONMENT_ID={ENVIRONMENT_ID}\n", output.read_text())

    def test_permission_failure_before_update_is_fatal(self):
        with patch.object(monitor, "environment_details", return_value=environment()), patch.object(monitor, "discover_topology", side_effect=monitor.MonitorError("AccessDenied")):
            with self.assertRaisesRegex(monitor.MonitorError, "AccessDenied"):
                monitor.validate_before_update(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION)

    def test_operation_or_resource_change_during_preflight_blocks_update(self):
        for value in (None, {**snapshot(), "environment": environment(Status="Updating")}):
            with self.subTest(value=value), patch.object(monitor, "environment_details", return_value=environment()), patch.object(monitor, "discover_topology", return_value=TOPOLOGY), patch.object(monitor, "collect_snapshot", return_value=value):
                with self.assertRaises(monitor.MonitorError):
                    monitor.validate_before_update(self.aws, ENVIRONMENT_ID, ENVIRONMENT_NAME, APPLICATION)


class CliTests(unittest.TestCase):
    def test_nonfinite_time_budgets_are_rejected_before_aws_calls(self):
        base = ["deployment_monitor.py", "wait", "--environment-id", ENVIRONMENT_ID, "--environment-name", ENVIRONMENT_NAME, "--application-name", APPLICATION, "--version-label", VERSION]
        for option in ("--timeout-seconds", "--poll-seconds", "--stale-ready-grace-seconds"):
            for value in ("nan", "inf"):
                with self.subTest(option=option, value=value), patch.object(sys, "argv", [*base, f"{option}={value}"]), patch.object(monitor, "AwsCli") as client, redirect_stderr(io.StringIO()):
                    with self.assertRaises(SystemExit) as error:
                        monitor.main()
                    self.assertEqual(error.exception.code, 2)
                    client.assert_not_called()


if __name__ == "__main__":
    unittest.main()
