# The fork

How this fork (`datend3nker/OpenWatch`) tests changes before they go to
[Hale-MTU/OpenWatch](https://github.com/Hale-MTU/OpenWatch). This file and the fork's
workflow exist only here.

## Branches

- `review` is the fork's default branch: upstream's `main` with the branches under test merged
  in. Nothing is developed on it.
- A change is a branch from upstream's `main`, as for any upstream PR. It reaches `review`
  through a pull request into `review`, never straight.
- Upstream's `main` comes into `review` by a merge (`git merge upstream/main`), not a rebase,
  so the fork releases stay on one line.
- The submodules come from the forks' own `review` branches
  ([datend3nker/health-calculations](https://github.com/datend3nker/health-calculations),
  [datend3nker/OpenLink](https://github.com/datend3nker/OpenLink)), which run the same way, as
  does the OpenVitals fork ([datend3nker/OpenVitals-Wearos](https://github.com/datend3nker/OpenVitals-Wearos)).
  `submodule-pointers` (verify) holds each pointer to a commit on that `review`; a change that
  needs a library change lands it in the library fork's `review` first.
- A branch that goes upstream keeps upstream's `.gitmodules` and a pointer upstream has; when it
  needs the fork's pointer, a `review-in/<branch>` branch merges it into `review` and moves the
  pointer there. An upstream PR opened before testing stays a draft.

## A change, start to end

1. Branch from `upstream/main`, push to the fork, open a PR into `review`. The template holds
   the test checklist; label it `needs-testing`, and `fork-only` if it never goes upstream.
2. `verify` runs on the PR. Merge it when green.
3. The merge into `review` builds a release, `fork-N`, a GitHub prerelease with the phone and the
   watch app. Its notes list the PRs merged since the last one.
4. Install it (`adb install -r`), test, tick the PR's checklist and write the release into it.
   When it is all ticked: label `tested` instead of `needs-testing`.
5. Open the upstream PR from the same branch, unless it is `fork-only`, and link it in the
   checklist.

What is under test: [`is:pr label:needs-testing`](https://github.com/datend3nker/OpenWatch/pulls?q=is%3Apr+label%3Aneeds-testing).
What is tested and waits for upstream: [`is:pr label:tested -label:fork-only`](https://github.com/datend3nker/OpenWatch/pulls?q=is%3Apr+label%3Atested+-label%3Afork-only).

## The release

`fork-release.yml` builds the `ci` type: `tech.mmarca.openwatch.ci`, `-ci` after the version
name, beside the Play app and the debug build. It is signed with the fork's debug key, the
`FORK_DEBUG_KEYSTORE_B64` secret (`base64 -w0 ~/.android/debug.keystore | gh secret set
FORK_DEBUG_KEYSTORE_B64`), so a release installs over the last one and over a local ci build
and keeps the watch's data. Upstream's `release` and `wiki` workflows do not run on the fork.
