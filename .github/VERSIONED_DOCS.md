# Versioned Documentation System

This document explains how the versioned documentation system works for the Higher-Kinded-J book.

## Overview

The documentation now supports multiple versions, allowing users to view docs for both:
- **Latest (Snapshot)**: Always reflects the current `main` branch
- **Tagged Releases**: Specific versions like v0.1.9, v0.1.8, etc.

Users can switch between versions using a dropdown selector in the book's menu bar.

## Architecture

### Directory Structure

The documentation is deployed to `higher-kinded-j.github.io` with the following structure:

```
higher-kinded-j.github.io/
├── index.html              # Root redirect page (redirects to stable version)
├── versions.json           # Metadata about all versions
├── announcement.json       # The site announcement, or {} for none
├── latest/                 # Snapshot from main branch
│   ├── index.html
│   ├── home.html
│   └── ...
├── v0.1.9/                 # Tagged release v0.1.9
│   ├── index.html
│   ├── home.html
│   └── ...
└── v0.1.8/                 # Tagged release v0.1.8
    └── ...
```

### Key Components

1. **Deployment Workflow** (`.github/workflows/deploy-mdbook-versioned.yml`)
   - Triggers on push to `main` (for changes to `hkj-book/`, workflow, or scripts) OR when a version tag is pushed
   - Deploys to `/latest/` for main branch commits
   - Deploys to `/vX.Y.Z/` for tagged releases
   - Updates `versions.json` metadata file
   - Replaces only the deployed version's directory
   - Updates root `index.html` to redirect to stable version, naming `/latest/` as its canonical page
   - After a `/latest/` deploy, tells IndexNow which pages changed (see Search Engines below)

2. **Version Metadata** (`versions.json`)
   - Tracks all available documentation versions
   - Identifies the latest stable (tagged) release
   - Used by the version switcher UI

3. **Version Switcher UI**
   - **HTML**: Added to `hkj-book/theme/index.hbs`
   - **JavaScript**: `hkj-book/theme/version-switcher.js`
   - **CSS**: `hkj-book/theme/additional-hkj.css`
   - Displays a dropdown in the menu bar
   - Shows version badges
   - Displays outdated version warnings

4. **Site Announcement**
   - **Data**: `.github/scripts/announcement.json`, checked and copied to the root by each `/latest/` deploy
   - **JavaScript**: `hkj-book/theme/announcement.js`, in every copy from 0.6.0, and in an older copy re-deployed with the current theme
   - **CSS**: `hkj-book/theme/additional-hkj.css`
   - Shows one line of news above every page, until its last day or until the reader closes it
   - `docs/STYLE-GUIDE.md`, "Site Announcements", says how to post one

5. **Search Engines**
   - **Key**: `.github/scripts/indexnow-key.txt`. Every deploy serves it from the root as `/{key}.txt`, which proves to the IndexNow engines that a list comes from this site. The key is no secret: this repository is public. All anyone else can do with it is ask the engines to crawl this site's pages. To replace it, change the file; the old key file stays at the root until a run of the root cleanup below.
   - **Ping**: once a `/latest/` deploy has pushed, `indexnow_ping.py` sends Bing and the other engines that take IndexNow the pages whose content changed, after the site serves the key and the first of those pages, or after about ten minutes. Only pages the sitemap lists count, and a page whose only change is the change-tracking manifest every page carries does not. The first deploy after a release names nearly every page, because each page's structured data then names the new release. A failure leaves the deploy green, with an annotation in the run summary that says why.
   - **Recrawl**: a change made outside a `/latest/` deploy reaches no engine by itself. The root cleanup below asks the IndexNow engines to recrawl every `/latest/` page and every old root redirect, and on a tidy root that is all it does.
   - **Context7**, which coding agents ask for library docs, lists HKJ as `/llmstxt/higher-kinded-j_github_io_llms_txt`, read from `/latest/llms.txt`. A pushed release tag asks it to refresh, with the read-only Context7 API key in the `CONTEXT7_API_KEY` repository secret; without the secret, the deploy notes the skip. If that deploy fails, ask for the refresh on the library's page on Context7 instead. Between releases Context7 refreshes on its own schedule. It refreshes on request only a library under a million tokens; HKJ's is about 680,000.
   - **DeepWiki** refreshes its wiki of the repository every week, because the README carries its badge.
   - **Google**: Search Console treats the site as ours while `googleccde36dfc0d61673.html` is at the root, where every deploy copies it from `.github/scripts/`; some time after the file goes, Google stops treating the site as ours. Google takes no IndexNow. It reads `latest/sitemap.xml`, which `robots.txt` names. To ask it to recrawl, open Search Console, resubmit `https://higher-kinded-j.github.io/latest/sitemap.xml`, and use URL Inspection's **Request indexing** on the pages that matter most, such as the home page, the quickstart and the cheatsheet.

6. **Scripts**
   - `update_versions.py`: Updates versions.json metadata
   - `root-index.html`: Landing page with version selection
   - `announcement-check.cjs`: Checks `announcement.json` in Book Checks and before the deploy copies it
   - `redirect_old_root.py`: Turns a copy of the book left at the root into redirects to `/latest/`, run by `cleanup-old-docs.yml`
   - `indexnow_ping.py`: Tells the IndexNow engines which pages changed, after each `/latest/` deploy, or asks them to recrawl every `/latest/` page and old root redirect, from `cleanup-old-docs.yml`

## Usage

### For End Users

1. **Accessing Documentation**
   - Visit `https://higher-kinded-j.github.io/` (redirects to stable version)
   - Or directly: `https://higher-kinded-j.github.io/latest/`
   - Or specific version: `https://higher-kinded-j.github.io/v0.1.9/`

2. **Switching Versions**
   - Use the dropdown selector in the top-left menu bar
   - The system preserves your current page when switching (if available)
   - Falls back to home page if the page doesn't exist in target version

3. **Version Indicators**
   - **Badge**: Shows current version next to book title
   - **Warning Banner**: Appears when viewing outdated versions
   - **Dropdown**: Shows all available versions

### For Maintainers

#### Deploying Latest (Snapshot)

The latest snapshot deploys automatically when changes are pushed to `main`:

```bash
git checkout main
# Make changes to hkj-book/...
git commit -m "docs: Update documentation"
git push origin main
```

This triggers the workflow and deploys to `/latest/`.

#### Releasing a New Version

To create a new versioned release:

1. **Run the pre-release checks** on the commit: in the Actions tab, run the **Pre-release checks** workflow on it with the mutation tests ticked, and go on only when it passes. The publish workflow does not check this.

2. **Tag the release** (following the library version):
   ```bash
   git tag v0.1.10
   git push origin v0.1.10
   ```

3. The workflow automatically:
   - Detects the version tag
   - Builds the book
   - Deploys to `/v0.1.10/`
   - Updates `versions.json` with the new version
   - Marks it as the new stable version
   - Asks Context7 to refresh HKJ's library (see Search Engines above)

#### Manual Deployment

You can also trigger deployment manually via GitHub Actions:

1. Go to Actions → "Deploy Versioned mdBook"
2. Click "Run workflow", and leave "Use workflow from" on `main`: a run from a tag uses that tag's workflow, theme and scripts
3. Enter the version (e.g., `v0.1.9` or `latest`)
4. Click "Run workflow"

Re-deploying a release takes its pages, and the code samples they include, from the tag. The theme, the scripts and the redirects come from the branch the workflow runs on, so a fix to any of them reaches an old release this way. A redirect from a page the release still has is dropped. `CONTRIBUTING.md`, `LICENSE.md` and `CODE_OF_CONDUCT.md` come from that branch too.

Run one deployment at a time, and wait for it to finish. A merge to `main` that touches `hkj-book/`, `.github/scripts/` or this workflow starts one too, as does a release tag. Each pushes to the same site repository, so when two overlap the later push can be rejected. Nothing is lost: click "Run workflow" again for that version, not "Re-run jobs", which builds the old commit.

#### Backfilling Old Versions

To add an earlier release's documentation, run the workflow as above with its tag as the version, one release at a time. There is nothing to check out.

## Version Metadata Format

The `versions.json` file has the following structure:

```json
{
  "latest": {
    "path": "/latest/",
    "label": "Latest (Snapshot)",
    "version": "main",
    "updated": "2025-01-20T10:30:00Z"
  },
  "stable": "v0.1.9",
  "versions": [
    {
      "version": "v0.1.9",
      "path": "/v0.1.9/",
      "label": "v0.1.9",
      "releaseDate": "2025-01-15T14:20:00Z"
    },
    {
      "version": "v0.1.8",
      "path": "/v0.1.8/",
      "label": "v0.1.8",
      "releaseDate": "2024-12-20T09:15:00Z"
    }
  ]
}
```

## Technical Details

### Version Detection

The version switcher JavaScript detects the current version from the URL path:
- `/latest/hkts/usage-guide.html` → version = "latest"
- `/v0.1.9/hkts/usage-guide.html` → version = "v0.1.9"

### URL Preservation

When switching versions, the system tries to preserve the current page path:
- Current: `/latest/hkts/usage-guide.html`
- Switch to v0.1.9: `/v0.1.9/hkts/usage-guide.html`
- If page doesn't exist: `/v0.1.9/home.html` (fallback)

### Outdated Version Warnings

If you're viewing a version that's not the latest or stable, a warning banner appears at the top of the content area.

### Responsive Design

- Desktop: Full version selector and badges visible
- Tablet: Compact version selector
- Mobile: Version selector hidden to save space

## Migration Notes

### Old Workflow

The old workflow (`.github/workflows/deploy-mdbook.yml`) deployed directly to the root of `higher-kinded-j.github.io`. Its push trigger was turned off when versioning arrived, but it could still be run by hand, and a run of it left a copy of the book at the root, which search engines indexed beside `/latest/`. It has been removed. [Cleanup Old Root Documentation](#cleanup-old-root-documentation) turns such a copy into redirects.

### New Workflow

The new workflow (`.github/workflows/deploy-mdbook-versioned.yml`) deploys to versioned subdirectories.

### Transition Plan

1. ✅ New workflow created
2. ✅ Test the new workflow
3. ✅ Remove the old workflow
4. ⏳ Optionally backfill previous versions

## Troubleshooting

### Version Selector Not Showing

- Check that `versions.json` exists at the root of the site
- Verify JavaScript console for errors
- Ensure `version-switcher.js` is being loaded

### Wrong Version Detected

- Check the URL path format
- Verify the version directory exists
- Look at browser console for detection logic output

### Deployment Failures

- Check GitHub Actions logs
- Verify `GH_PAGES_PAT` secret is set and valid
- Ensure Python scripts are executable

## Cleanup Old Root Documentation

A copy of the book that the old workflow wrote to the root of the gh-pages repository may still be there. None of its pages names a `/latest/` page as canonical, so search engines index them beside `/latest/`. To turn it into redirects:

1. Wait until no deploy is running: both workflows push to the gh-pages repository's `main`, and a push that loses the race is rejected (nothing is lost; run it again).
2. Go to **Actions** → **Cleanup Old Root Documentation** and click **Run workflow**.
3. Run first with `dry_run=true`. The log lists each page it would rewrite (`REDIRECT`) and each file it would delete (`REMOVE`), then a summary, then the URLs it would ask the IndexNow engines to recrawl. No `REDIRECT` or `REMOVE` line should name `latest/`, a version directory or a file in the list below. A version directory is kept only if its name is `v` and a digit, as a release tag's is, so check one deployed by hand under any other name.
4. If the list looks correct, run again with `dry_run=false` to make the changes and ask for the recrawl.

The workflow runs `.github/scripts/redirect_old_root.py`, which replaces each old page that has a page at the same path under `/latest/` with the book's redirect page (`hkj-book/theme/redirect.hbs`), pointed at that page. Where the `/latest/` page is itself one of the book's redirects, it points at the page that one reaches. It deletes every other file at the root, `print.html` and `toc.html` included, except:
- `index.html` (redirect page)
- `versions.json` (version metadata)
- `404.html`, `robots.txt`, `llms.txt`, `llms-full.txt`, `preview.png`, `announcement.json`, Google Search Console's verification file `googleccde36dfc0d61673.html`, and the IndexNow key file, named after the key in `.github/scripts/indexnow-key.txt` (written to the root by the deploy)
- `latest/` (snapshot directory)
- the version directories, such as `v0.6.0/`
- `.nojekyll` and `CNAME` (GitHub Pages config)

Last, the workflow runs `.github/scripts/indexnow_ping.py --all`, which asks the IndexNow engines to recrawl every old page at the root that redirects, so they find each redirect, and every page in `/latest/`'s sitemap. It waits until the site serves the key and the first of those pages, or for about ten minutes, before it sends the list.

Running it again changes nothing at the root while `/latest/` and `redirect.hbs` stay as they are, and asks for the recrawl again. Run it that way after a change across the site that no `/latest/` deploy announced, or after a failed ping: IndexNow asks for changed pages only.

## Future Enhancements

Potential improvements to consider:

- [ ] Version comparison view
- [ ] Automated version archival (remove old versions)
- [x] ~~Better 404 handling for missing pages in specific versions~~ - Custom 404.html redirects old root URLs to `/latest/`.
- [ ] Version-specific search indices
- [ ] RSS feed for documentation updates
- [ ] Version aliases (e.g., `/stable/` pointing to latest stable)

## References

- Workflow: `.github/workflows/deploy-mdbook-versioned.yml`
- Scripts: `.github/scripts/update_versions.py`, `.github/scripts/root-index.html`, `.github/scripts/announcement.json`, `.github/scripts/announcement-check.cjs`
- Root cleanup: `.github/workflows/cleanup-old-docs.yml`, `.github/scripts/redirect_old_root.py`
- Search engines: `.github/scripts/indexnow_ping.py`, `.github/scripts/indexnow-key.txt`, `.github/scripts/googleccde36dfc0d61673.html`
- Theme files: `hkj-book/theme/index.hbs`, `hkj-book/theme/version-switcher.js`, `hkj-book/theme/announcement.js`, `hkj-book/theme/additional-hkj.css`
