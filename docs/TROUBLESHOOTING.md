# Troubleshooting Studio

## Reproduce save and navigation issues

Use a [disposable sandbox](DEVELOPER_GUIDE.md) and a draft you own. Never run this exercise against a live brand.

1. Open the same draft in two tabs. In the first change a path description twice quickly. Confirm the last text survives save and reload. Under slow network simulation, edit again while a save is pending. Only the submitted snapshot should be acknowledged.
2. Add a backup token and reorder a path. Undo and redo. Reload after saving and compare path IDs, indices and backup lists. Use `npm test` in `src/main/ui` to check the pure transformations.
3. Leave the second tab on its original revision. Save in the first tab and attempt a conflicting edit in the second. A stale save must leave the newer revision intact. Inspect local changes before choosing **Reload latest**. Confirming discard clears unsaved changes and undo history.
4. With a fresh revision, simulate an offline save in one tab. Restore connectivity and choose **Retry save**. Verify the pending indication clears. A revision conflict requires comparison before retry.
5. Open a request from a filtered queue. Switch brands and use Back. The brand switch should clear the previous request context. Back should restore the request and the queue filters on return.

## Find the relevant evidence

| Symptom | First check | Next step |
|---|---|---|
| An edit is invisible | Check address, environment, request ID and selected version. | Vite serves source. Spring serves built assets. Compare the script filename in the loaded page with `src/main/resources/static/index.html`. A custom static location may point elsewhere. |
| A test passes locally but CI fails | Compare JDK and Node versions, lockfile and working directory. | Run the failing command from [the guide](DEVELOPER_GUIDE.md). Use JDK 17 for Spotless. |
| SQLite is busy | Check for concurrent tests or another process using the same configured database. | Use a fresh sandbox or run suites sequentially. Keep the original database intact. |
| Approval is missing | Inspect the response's actions, next role, assignee, content editor and business signer. | Use [the independent approval example](POLICY_WORKFLOW.md). A new or unknown server state opens read-only in Studio. |
| Review is blocked | Check unresolved threads, stale baseline, proposed scenarios and issues. | Resolve the relevant discussion or compare the current release. An author rebase requires fresh sign-offs. |
| Release stays in VERIFYING | Inspect pending reader IDs and the installed version. | Check the configured environment and reader receipts. Confirm after evidence arrives. Confirming does not republish. |
| A prompt disappeared | Check the matched rule, effective target, active path, waiver IDs and blocked slots. | Compare [B and C](AUTHENTICATION_FLOW.md) and the policy snapshot for this session. |

For a reproducible report include the synthetic scenario ID, brand, revision, expected and actual prompt **types**, and failing test name. Omit caller data, raw token values and staff credentials.
