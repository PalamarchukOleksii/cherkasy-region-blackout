// Starts the Pages workflow on a reliable schedule: GitHub delays or skips its own cron runs.
// Needs the GITHUB_TOKEN secret: a fine-grained token for this repo with Actions read and write.
export default {
  async scheduled(event, env) {
    const res = await fetch(
      "https://api.github.com/repos/PalamarchukOleksii/cherkasy-region-blackout/actions/workflows/pages.yml/dispatches",
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${env.GITHUB_TOKEN}`,
          Accept: "application/vnd.github+json",
          "Content-Type": "application/json",
          "User-Agent": "pages-cron",
        },
        body: JSON.stringify({ ref: "main" }),
      },
    );
    if (!res.ok) throw new Error(`GitHub ${res.status}: ${await res.text()}`);
  },
};
