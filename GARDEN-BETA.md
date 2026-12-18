# Garden map beta (experimental)

The fork adds a `garden_map` tool to the original phone agent. It is available only when screenshots are enabled and the user explicitly requests garden mapping. The tool never swipes, taps, buys or edits game items. The existing phone agent can navigate using its normal guarded tools. No new Android permission or account secret is added.

## Test

Open Last Beacon, enter the garden, manually choose a fixed zoom. In one new conversation ask:

> Survey my garden using the garden_map tool. Capture the initial view, then perform one small camera swipe at a time across empty water, wait for motion to settle, and call garden_map capture after every swipe. Keep zoom and orientation fixed and keep at least 60% overlap. If a match is rejected, return toward the last verified landmark. Never guess the position or touch purchase/placement controls. Call garden_map preview after surveying. Report which four corners are actually visible and which remain unverified. Stop before any purchase, movement of decorations, or construction.

The registration is an experimental local chroma-feature translation matcher, not full OpenCV SLAM. Animated water, textureless regions, HUD, perspective shifts, and rotation can defeat it; reject uncertain alignments rather than inventing coordinates. Stored positions are relative pixels, not game units. Gray preview areas were not observed; cyan is only a candidate area, not proof that a decoration fits. The map is private app data, capped at 80 frames. Use garden_map reset to clear it. Preview is not a live screen: inspect the live screenshot before using touch tools. The model can see a preview if requested.

Build in GitHub Actions on garden-map-beta and download the artifact. This is a debug build; its signing certificate differs from the official APK. Android won't accept it as an update over the official app. Save anything you need first. Disable the official accessibility service before testing, and don't uninstall it until you are ready. The beta has not been tested on a real game or device.
