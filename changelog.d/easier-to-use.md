### Changed
- Searching in Settings leads to the setting itself: the page scrolls to it and it lights up for a moment. Back returns to the results.
- Settings keeps its place in the list when you come back from one of its pages.
- Screen readers: the controls of a past video can be brought back once hidden, tabs and menus say what is selected, sliders say their name and value, and the titles of pages are headings. Controls over the video stay longer if the phone is set to give you more time.
- A past video playing in the background uses a little less battery.

### Fixed
- On narrow screens or with large text, the title "Moderation" is no longer cut off.
- On a channel's page, the Follow button no longer sticks out past the margin.
- The question before sending a message twice, the lurk priorities and the tip about the menu over the stream are in all 14 languages instead of English.
- A video opened from a link shows no empty title and picture while its details are missing.

### Developer
- One labelled slider (`ValueSlider`), one sheet state (`rememberFullSheetState`) and `launchToEnd` replace repeated and deprecated code. Compiler warnings went from over 22 to 6.
