import { createAgentBrowserSnapshot } from "@agent-browser/sandbox/vercel";

const snapshotId = await createAgentBrowserSnapshot({
  runtime: "node24",
  timeout: 5 * 60 * 1000,
  install: {
    installBrowser: true,
    installSystemDependencies: true,
  },
  onStep: ({ step, status, elapsed }) => {
    process.stdout.write(
      "[" + status + "] " + step + (elapsed === undefined ? "" : " (" + elapsed + " ms)") + "\n"
    );
  },
});

process.stdout.write("\nBrowser snapshot created. Configure SPACEDRIVE_BROWSER_SANDBOX_SNAPSHOT_ID in the intended Vercel environment only.\n");
process.stdout.write(snapshotId + "\n");
