#!/usr/bin/env python3
import unittest

from prune_artifacts import replaced, runs_to_prune


def names(old, new):
    return [artifact["name"] for artifact in replaced([{"name": name} for name in old], new)]


class PruneTest(unittest.TestCase):
    def test_apk_of_an_older_commit_is_replaced(self):
        self.assertEqual(
            names(["sheep-counter-aaaaaaa-debug.apk", "build-reports"], ["sheep-counter-bbbbbbb-debug.apk", "build-reports"]),
            ["sheep-counter-aaaaaaa-debug.apk", "build-reports"],
        )

    def test_what_the_new_run_did_not_upload_is_kept(self):
        old = ["verification-level-2", "camera-flow.mp4", "sheep-counter-aaaaaaa-benchmark.apk"]
        self.assertEqual(names(old, ["verification-level-1", "sheep-counter-bbbbbbb-debug.apk"]), [])
        self.assertEqual(names(old, []), [])

    def test_only_runs_of_this_repository(self):
        def run(number, repo):
            return {"id": number, "head_repository": repo and {"full_name": repo}}

        runs = [run(4, "me/app"), run(3, "me/app"), run(2, "fork/app"), run(1, "me/app"), run(0, None)]
        self.assertEqual(runs_to_prune(runs, "me/app", before=3), [1])
        self.assertEqual(runs_to_prune(runs, "me/app"), [4, 3, 1])


if __name__ == "__main__":
    unittest.main()
