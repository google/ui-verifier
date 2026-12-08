#!/usr/bin/env python3
# Copyright 2026 Google LLC
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Checks a staged Maven repository against the Maven Central requirements.

Usage: check_maven_bundle.py <staging-dir> [--expect-signatures]

For every published version directory under <staging-dir>, it checks that the
POM names the project, its description, URL, license, developers, and source
control; that the main artifact, the sources jar, and the javadoc jar are
present; that every file has .md5 and .sha1 checksums; and, with
--expect-signatures, that every file has an .asc signature. It exits with 1 and
lists the problems when any check fails.
"""

import pathlib
import sys
import xml.etree.ElementTree as ET

POM_NS = {"m": "http://maven.apache.org/POM/4.0.0"}
REQUIRED_POM_PATHS = [
    "m:name",
    "m:description",
    "m:url",
    "m:licenses/m:license/m:name",
    "m:licenses/m:license/m:url",
    "m:developers/m:developer/m:name",
    "m:scm/m:url",
    "m:scm/m:connection",
]
CHECKSUM_SUFFIXES = (".md5", ".sha1", ".sha256", ".sha512")


def is_payload(path):
  return not path.name.startswith("maven-metadata") and not path.name.endswith(
      CHECKSUM_SUFFIXES + (".asc",)
  )


def check_version_dir(version_dir, expect_signatures):
  problems = []
  artifact_id = version_dir.parent.name
  version = version_dir.name
  if version.endswith("-SNAPSHOT"):
    return [
        f"{version_dir}: Maven Central takes no snapshots; stage a release"
        " version with -PVERSION_NAME=<version>"
    ]
  base = f"{artifact_id}-{version}"
  poms = list(version_dir.glob(f"{base}.pom"))
  if not poms:
    return [f"{version_dir}: no {base}.pom"]
  root = ET.parse(poms[0]).getroot()
  for path in REQUIRED_POM_PATHS:
    element = root.find(path, POM_NS)
    if element is None or not (element.text or "").strip():
      problems.append(f"{poms[0].name}: missing <{path.replace('m:', '')}>")
  packaging = root.findtext("m:packaging", default="jar", namespaces=POM_NS)
  main_suffix = ".aar" if packaging == "aar" else ".jar"
  for name in [base + main_suffix, f"{base}-sources.jar", f"{base}-javadoc.jar"]:
    if not (version_dir / name).is_file():
      problems.append(f"{version_dir}: missing {name}")
  for payload in sorted(p for p in version_dir.iterdir() if is_payload(p)):
    for suffix in (".md5", ".sha1"):
      if not payload.with_name(payload.name + suffix).is_file():
        problems.append(f"{payload.name}: missing {suffix}")
    if expect_signatures and not payload.with_name(payload.name + ".asc").is_file():
      problems.append(f"{payload.name}: missing .asc signature")
  return problems


def main(argv):
  if len(argv) < 2:
    print(__doc__)
    return 64
  staging = pathlib.Path(argv[1])
  expect_signatures = "--expect-signatures" in argv[2:]
  version_dirs = sorted({pom.parent for pom in staging.rglob("*.pom")})
  if not version_dirs:
    print(f"no POM under {staging}")
    return 1
  problems = []
  for version_dir in version_dirs:
    problems.extend(check_version_dir(version_dir, expect_signatures))
  for problem in problems:
    print(f"ERROR: {problem}")
  print(f"checked {len(version_dirs)} artifacts, {len(problems)} problems")
  return 1 if problems else 0


if __name__ == "__main__":
  sys.exit(main(sys.argv))
