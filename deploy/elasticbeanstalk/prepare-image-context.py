#!/usr/bin/env python3
"""검증한 통합 bootJar에서 운영 Docker 이미지의 입력 레이어를 만든다."""

import io
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path


def check_resources(archive, prefix=""):
    for entry in archive.namelist():
        if not entry.startswith(prefix) or entry.endswith("/"):
            continue
        resource = entry.removeprefix(prefix)
        name = resource.rsplit("/", 1)[-1]
        if resource == "firebase/.gitkeep" and not archive.read(entry).strip():
            continue
        if (
            resource.startswith("firebase/")
            or name.startswith(".env")
            or re.fullmatch(r"firebase-service-account.*\.json", name)
            or name.endswith((".pem", ".p12", ".jks"))
        ):
            raise SystemExit(f"Runtime secret resource must not be packaged: {resource}")


def main():
    root = Path(__file__).resolve().parents[2]
    jars = list((root / "landy-apis/build/libs").glob("landy-apis-*.jar"))
    if len(jars) != 1:
        raise SystemExit("Exactly one landy-apis bootJar is required; run :landy-apis:bootJar first.")
    jar = jars[0]
    # 호스트에서 만든 JAR도 기존 소스 Docker context와 같은 비밀 리소스 제외 규칙을 지킨다.
    # 외부 SDK가 배포하는 인증서 등은 대상이 아니며, 업무 모듈의 리소스만 확인한다.
    with zipfile.ZipFile(jar) as archive:
        check_resources(archive, "BOOT-INF/classes/")
        for entry in archive.namelist():
            if re.fullmatch(r"BOOT-INF/lib/landy-[^/]+\.jar", entry):
                with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as module:
                    check_resources(module)

    destination = root / "build/container"
    if destination.exists():
        raise SystemExit("build/container already exists; remove the previous generated context first.")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="container-", dir=destination.parent) as temporary:
        layers = Path(temporary) / "layers"
        subprocess.run(
            [
                "java", "-Djarmode=tools", "-jar", str(jar), "extract", "--layers",
                "--application-filename", "app.jar", "--destination", str(layers),
            ],
            check=True,
        )
        (layers / "application/app.jar").chmod(0o644)
        for directory in ("gc", "logs"):
            (layers / "runtime" / directory).mkdir(parents=True, mode=0o755)
        layers.rename(destination)
    print(f"Prepared runtime image layers from {jar.name}")


if __name__ == "__main__":
    main()
