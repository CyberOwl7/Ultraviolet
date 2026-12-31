### Changed
- **Less battery with the screen off, while lurking and for background lurks:** a picture nobody sees is no longer decoded.
  The stream keeps loading and playing as before, and the picture is back right away when you return to it.
- **Background lurks** and missed-stream saves, always muted, no longer decode or play their sound either.
- **The player wakes the processor less often** whenever no picture is shown.

### Fixed
- The screen stayed on in the multi-view after every stream had ended or was stopped, and with *Audio only* in the mini player.
- The dropped frames figure no longer counts the time the picture was out of sight.
