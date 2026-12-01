#!/usr/bin/env bash
#-------------------------------------------------------------------------------
# Copyright 2021-2026 Amit Kumar Mondal
# 
# Licensed under the Apache License, Version 2.0 (the "License"); you may not
# use this file except in compliance with the License.  You may obtain a copy
# of the License at
# 
#   http://www.apache.org/licenses/LICENSE-2.0
# 
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
# WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
# License for the specific language governing permissions and limitations under
# the License.
#-------------------------------------------------------------------------------
set -e

echo "🏁 Retrieving Version"
version=$(cat cnf/version/app.version)
version_without_snapshot=${version%".SNAPSHOT"}

read -p "Enter the next version (e.g. 1.2.0): " next_version
if [ -z "$next_version" ]; then
	echo "Error: Next version cannot be empty."
	exit 1
fi

if [[ ! "$next_version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
	echo "Error: Next version must be in the format X.Y.Z (e.g., 1.2.0)"
	exit 1
fi

echo ""
echo "--------------------------------------------------"
echo "Current Version (to be released): $version_without_snapshot"
echo "Next Snapshot Version           : $next_version.SNAPSHOT"
echo "--------------------------------------------------"
echo ""

read -p "Do you want to proceed? (y/n) " -n 1 -r
echo
if [[ ! $REPLY =~ ^[Yy]$ ]]; then
	echo "Release cancelled."
	exit 1
fi

echo "🏁 Updating Version"
version_without_snapshot=${version%".SNAPSHOT"}
echo "$version_without_snapshot" > cnf/version/app.version

echo "🏁 Updating package.json Version"
npm version "$version_without_snapshot" --no-git-tag-version --allow-same-version

echo "🏁 Committing Release Preparation"
git add cnf/version/app.version package.json
git commit -s -m "🏁 REL v$version_without_snapshot Preparation"

echo "🏁 Creating Tag: v$version_without_snapshot"
git tag "v$version_without_snapshot"

baseline_version=$version_without_snapshot

echo "🏁 Updating OSGi.fx Snapshot Version to $next_version"
echo "🏁 Updating OSGi.fx Baseline Version to $baseline_version"

echo "$next_version.SNAPSHOT" > cnf/version/app.version
echo "$baseline_version" > cnf/version/baseline.version

echo "🏁 Updating package.json Version to Next Snapshot"
node -e '
const fs = require("fs");
const pkg = JSON.parse(fs.readFileSync("package.json", "utf8"));
pkg.version = process.argv[1];
fs.writeFileSync("package.json", JSON.stringify(pkg, null, "\t") + "\n");
' "$next_version-SNAPSHOT"

echo "🏁 Committing Next Development Cycle Preparation"
git add cnf/version/app.version cnf/version/baseline.version package.json
git commit -s -m "🏁 Next Development Cycle Preparation"

echo "🏁 Pushing branch and release tag to remote"
git push origin HEAD
git push origin "v$version_without_snapshot"