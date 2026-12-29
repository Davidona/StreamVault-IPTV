# Changelog

All notable product changes are recorded in this document.

## [1.3.1]

### Added

- Some TVs and soundbars accept Dolby or surround sound and then play nothing. The player's audio menu now has "No sound?" for those formats: the app decodes that format itself, in stereo, restarts where you were and remembers it on this device. The same row brings back normal sound, and clearing the learned compatibility data in Settings does too. Thanks to @Utaku08 for reporting the problem and for the original approach.
- Settings > Playback > Audio > "Force stereo" plays all sound in stereo, with passthrough off.
- A forgotten parental PIN can be reset with a recovery code. Setting or changing the PIN shows a 12-digit code once; write it down, and choose "Forgot PIN?" where the PIN is asked for in Settings. If you already have a PIN, get a code with Settings > Privacy > Recovery code. It works offline, needs no account, and is not included in backups.
- Casting: opening another film, episode or channel while the TV plays something you cast now asks where it should go, on TV or on this phone. "Play on this phone" leaves the TV playing, and both keep their own place. Opening what is already on the TV shows its controls instead. Settings > Playback > Audio > "When casting, open new titles" can answer for you every time.
- Search can look in the TV guide too. Turn on "Include TV guide" on the Search screen, on TV and phone, and search for a team, a show or a film: Live TV results then list the channels that have it on now, with the programme, under "On now", and the channels with a matching name under "Channels". Switch from "On now" to "Next 24 h" under the toggle to add a "Later" group, soonest first, with the day and time; opening one of those shows the programme in the TV guide, where you can set a reminder or record it. When nothing that matches is on now, a button looks in the next 24 hours. Words can be in any order and accents do not matter. The guide is off by default, and both choices are remembered and included in backups.
- "Check channels" in Search (All and Live TV) and in a sports event's channel list, on TV and phone. It opens each channel in turn without showing it and writes what it measured on the channel: the real resolution (4K, 2K, FHD, HD or SD), frame rate and bitrate, "Not working", "Black screen", or "Audio only". Each number is colored by how good it is: green for good, amber for weak, plain in between, with 4K as a solid green block; the bitrate is judged for the picture size and video format, so 13 Mbps is good for 1080p and weak for 4K. "Color channel check results" in Settings > Live TV > Channel organization turns the colors off. A channel is only marked as a problem after two separate tests agree; if the account or this device may be the cause, it says "Couldn't check" instead. When the check ends, the channels are sorted best first: by resolution, then frame rate, then bitrate, with channels that have problems last; in Search, choosing A-Z in Sort keeps your order. It works together with "Include TV guide": search for a match, then check the channels showing it, and with "Next 24 h" each group is sorted on its own, while "Later" stays in time order. The check uses one connection, gives way to recordings and playback, and stops when you open a channel or leave.
- Mark as watched or unwatched, on TV and phone: a movie on its page or in its long-press menu, one episode, everything up to an episode, or a whole season. A tick now shows on watched episodes and posters. Marking old episodes does not move the place where you really are in a series, and marking as unwatched clears the resume position. Grouped versions are marked together. It follows Google Drive sync, and Trakt is told about a minute later instead of up to 12 hours.
- Settings > Trakt > "Delete plays on Trakt when marked as unwatched". It is off by default. When it is on, only plays from before the mark are deleted.

### Fixed

- Searching in Arabic, Hebrew, Greek or Cyrillic now shows the exact matches almost at once and then adds the other spellings, instead of showing nothing for several seconds with a large library. While nothing has been found yet, Search says it is still searching instead of "No matches". Thanks to @DefiniteCoding (#424).
- With grouped channels, Search no longer lets a version in a hidden category, or a locked or adult one that parental control hides, stand in for the version you can see. Thanks to @DefiniteCoding (#424).
- With grouped channels, all versions of a channel now count as one search result, so they no longer push other channels off the list. Thanks to @DefiniteCoding (#424).
- Search on the Search screen and in Live TV, Movies and Series now finds every spelling of a word at once, with the best matches first, in Arabic, Hebrew, Greek and Cyrillic. In Arabic, a word is also found with or without "al-" and the letters written onto its front. After the update the app prepares this once in the background, pausing while something plays or a provider syncs; until then search works as before, and on TV Search, Movies and Series show how far it is. Thanks to @DefiniteCoding (#426).
- The other search boxes now ignore spelling differences in the same way: the TV guide, categories, multi-view, Sports, recordings, parental control, Settings and the channel move dialog. Digits are found in Arabic and Latin form. Thanks to @DefiniteCoding (#427).
- Long lists no longer make typing in these search boxes stutter, because the search runs in the background. Thanks to @DefiniteCoding (#427).
- A single tab in Search no longer says "No matches", or shows a count of 0, while that tab is still being searched and other tabs already have results.
- When part of a search fails, Search keeps the results it has already found instead of clearing them.
- On TV, Up and Down now leave a one-line text field while you type in it, so the buttons below it can be reached. Thanks to @DefiniteCoding (#428).
- After a search started from outside the app, such as by voice, choosing Live TV or another tab now opens that tab instead of the search again. Thanks to @DefiniteCoding (#428).
- Scrolling fast with the remote no longer makes the focus jump out of a list, to the top bar or to another column of a poster grid. The next press waits until the list has caught up. Thanks to @DefiniteCoding (#429).
- On TV, Down from the last text field when you save a single stream now goes to Save while you type too, not to Back.
- Phone search: the menu button on a poster no longer covers the favorite star.
- "Prefer passthrough" no longer undoes the automatic switch to the app's own audio decoder after the device's one has failed.
- When the device fails to output Dolby or surround sound, the player now tries the app's own decoder.
- Turning on audio/video sync no longer breaks the sound.
- Trakt: opening a series now marks the episodes Trakt has as watched. Before, a sync could only mark episodes of series you had opened earlier, so a new install showed almost no marks. This also works for series your provider does not identify, when the exact title and year match one show (#417).
- Trakt: series with a language or quality tag in their name, such as "EN - Breaking Bad" or "Breaking Bad 4K", are now found on Trakt (#417).
- Trakt: the sync result now says what the numbers mean: titles not found in your library, episodes that are marked when you open their series, and titles watched here that Trakt does not know. A series page now says when Trakt could not be reached, instead of that the show is unknown (#417).
- Grouped channels from an M3U playlist: switching to another version or stream format now plays it with its own referrer, user agent, other request headers and DRM settings, also when the player switches by itself.
- M3U playlists: a referrer, user agent or other request header with a character that HTTP does not allow, such as a curly quote or an accented letter, no longer stops the channel from playing. Only that header is left out.
- Some HLS live channels that stayed on "Buffering" although they play in VLC now start. Their H.264 video leaves out the markers between frames, and the app waited for them; direct MPEG-TS channels already played without them (#423).
- In Arabic, Hebrew and Persian, the left and right keys in the player's questions, such as "Resume?", no longer jump to the button on the other side.
- On TV, the left and right keys in a text field now move the cursor the way they point in Arabic, Hebrew and Persian text, and the show-password button is reached with the key that points at it.
- In Arabic, Hebrew and Persian, the right key in Settings now goes back to the section you are in, not to whichever one is level with the current row.
- In Arabic, Hebrew and Persian, Settings now names the corner the clock is really shown in, and describes the Classic movie layout with the right sides.
- In Arabic, Hebrew and Persian, the left and right keys in Live TV's category list now go the way the screen shows: Left to the channels, Right to the search.
- The live TV overlay no longer cuts off the time left near the end of a programme.
- On tablets held sideways, tapping the picture again now closes the live TV overlay.
- On Android 16, one press of Back in the player, in split screen or in a guide source field in Settings no longer goes back two steps.
- Catch-up on TV and on tablets held sideways now has the same controls as movies, with Restart and the programme archive, instead of an older panel.
- Tablets held sideways now show the same live TV overlay as a TV, instead of an older panel.
- On TV, the Menu button now opens the same live TV overlay as OK and Info, instead of an older panel.
- "Clear Watch History" now also deletes the history and watched ticks of Stremio add-on titles. Your Stremio library stays, and syncing your Stremio account does not bring the old history back.
- In incognito mode, the player no longer tells Stremio add-ons with the activity setting on what you play.
- Incognito mode now covers Stremio add-on titles too: what you play is no longer saved to the watch history or Continue Watching.
- Sports and very large channel lists open faster. In a test with 50,000 channels, Sports needed less than half the time.
- When a live channel's connection is closed again right after the player reconnected, the player now says so and offers Retry, instead of staying on a frozen picture.
- Movies, episodes and add-on titles watched in VLC, MX Player, Just Player, mpv or Vimu now start where you left off and save where you stopped, if the player reports it back.
- If live rewind stops working because of a connection problem, it now tries again by itself a few times instead of staying off until you change channel.
- Pressing rewind or pause twice in quick succession no longer leaves unused rewind files on the device until playback stops.
- When a portal (Stalker) stream drops, the player's own reconnect attempts now ask the portal for a new link instead of reusing the old, often single-use one.
- Sports uses less memory with very large channel lists.
- Combined sources that list each playlist's categories separately: two categories with the same name (for example from two playlists you named alike) no longer share one channel sort choice. Each keeps its own, starting from what you had.
- On TV, going back from a movie or series to the full library or an opened category puts the focus on the title you opened, instead of on the menu at the top or the first title.
- While you watch a movie, the Movies screen behind the player no longer re-reads your library every time the resume position is saved, which could cause stutter with very large libraries. It catches up when you come back.
- Portals that mix movies and series in one library: with parental control set to Hidden, adult and locked titles no longer appear inside a category.
- Home shelves and the Continue Watching and favorites rows of Movies and Series are filled with the next titles when hidden or protected ones are left out, instead of coming out short or empty.
- Movie and series lists no longer come out short, or empty, because hidden titles used up the places: with parental control set to Hidden, in searches and in libraries with more than 900 hidden categories.
- Casting with converted audio: the player's audio menu now lists the item's audio tracks and marks the one on the TV. Choosing another restarts the conversion with it, from where the TV is (live TV from the current moment). Before, the track could not be changed while casting.
- The small live preview and split screen now count as connections to your provider. A recording, or "Check channels", stops the preview when the account has no connection left for both, and the preview shows no video while recordings or casting use every connection (it tells you when a recording is the reason). Opening a previewed channel full screen now lets a recording of it share the same connection.
- The app no longer closes at start when the device can no longer read the saved provider password. Your channels, movies, favorites and history stay, playing or syncing asks you to enter the password again, and a new one can be saved with Edit in Settings > Providers.
- The parental PIN no longer relies on an encryption feature that only exists from Android 8, so setting and entering it works on Android 7.1.
- Going back to Search from a movie, series, channel or guide programme keeps your place in the results, instead of jumping to the top. If you had opened Search by voice, it also keeps what you typed since.
- On a phone, the clear (X) button in a search field now works on the first tap, also when the field is not being edited. Before, that tap only opened the keyboard.
- Greek, Hebrew, Chinese, Croatian, Polish, Norwegian, Korean and Romanian: the texts for "Schedule by time" and for starting, scheduling and stopping a recording were unreadable symbols. They are readable again.
- Leaving the player while the "Resume?" question was open no longer erases your saved position.
- While a repeating recording runs, the player now shows it as recording and "Stop recording" stops it, instead of cancelling the next run and ending the series.
- A temporary empty answer from an Xtream provider no longer wipes your movie or series library, categories and parental locks; the app keeps what you have and tries again.
- New movies and series added by your provider to a locked category are now locked too, and ones that had slipped through get locked at the next library update.
- A refresh that was interrupted or failed no longer stops all later automatic updates of that playlist, and devices already stuck recover by themselves.
- The startup channel no longer opens a locked, adult or hidden channel without a PIN. The next allowed favourite or recent channel plays instead, or Live TV opens.
- Split screen no longer plays a locked channel without the PIN. You are asked for it from Live TV and from the split screen channel picker, and locked channels are removed from split screen after the app locks again.
- The "Play channel" remote button on Live TV now asks for the PIN on a locked channel, like a normal click does.
- Channels from an M3U playlist now appear in the playlist's order, so "Move up" and "Move down" in your own playlists show in Live TV. Refresh the playlist once after updating.
- Stalker: opening a locked movie or series category no longer removes the lock from its titles, and new titles in it are locked too.
- With parental control set to Hidden, adult movies and series no longer appear in the Movies and Series screens.
- Locked movies and series opened from Home now ask for the parental PIN, as they already do in Movies, Series and Search.
- Continue Watching now leaves out hidden categories and, with parental control set to Private or Hidden, protected titles; at Locked it asks for the PIN.
- A network drop of a minute or two no longer ends a recording; it keeps reconnecting until the scheduled end and appends to the same file.
- A daily or weekly recording set while the programme is already on now records the whole programme on later days, not from the time you pressed the button.
- Pressing Back on the first provider setup screen could leave an empty or frozen screen; it now returns to the welcome screen.
- A playlist or account that failed to load was reported as "Provider saved"; setup now stays open and shows the reason, so the details can be corrected and tried again.
- Backups no longer fail after you delete a provider you had searched in, and deleting a provider now removes its search history.
- Backups with many hidden channels or categories, or with a large add-on, can now be restored, and an export that could not be restored now reports an error.
- Restoring a backup with "Keep existing" no longer unhides channels and categories you hid on this device, and restoring only preferences now brings back the backup's hidden channels.
- Restoring a backup with "Keep existing" no longer overwrites newer watch progress, your track and version choices, manual guide matches or split-screen presets.
- One episode that Trakt does not know no longer stops your watch history from uploading; it is counted separately and the rest is sent.
- Trakt now tracks episodes of series your provider does not identify, when the exact title and year match one show. Without a known year nothing is tracked.
- Linking or re-linking a Stremio account no longer replaces newer watch progress on this device with older account data, and saved titles stay saved.
- Backups of very large libraries no longer fail for lack of memory while collecting protected titles.
- Large channel lists open and update faster, and starting a channel no longer rebuilds them when nothing visible would change.
- Stalker portals that need a login and password can be added again, and a wrong password is now reported as a failed login.
- Stalker channels and films no longer stay unplayable for up to half an hour after the portal drops the login, for example when a second box uses the same MAC.
- One broken channel no longer stops a Stalker portal from logging in again, and portals that only offer films can now be added.
- Replay on Stalker portals that record channels themselves now asks the portal for the recording instead of showing the live channel.
- Provider changes you cancel, or that the app reports as not saved, are no longer applied later in the background.
- Pressing Pause or Rewind on live TV with full storage, or changing channel right after, no longer crashes the app.
- Rewinding a movie that is cast with converted audio now plays instead of buffering forever.
- Casting a live channel with converted audio no longer freezes on the TV when the provider closes the connection.
- Where you stopped watching a movie or episode on the TV is now kept, also when the phone converted its audio.
- Changing channel, or casting over something already playing on the TV, no longer leaves the converted cast dead.
- While casting, the player's play, pause and seek controls now work the TV, and picking another episode or channel plays it on the TV instead of the phone.
- Some channels played once and then showed a format error when you came back to them. They now open every time.
- When a channel or movie fails to play you now see the error, instead of an endless spinner or a black screen.
- A sleep or idle timer now stops playback that runs with the screen off or in the background, and nothing starts again by itself when you return.
- On phones, a long drag on the seek bar is no longer lost when the player controls hide.
- Choosing an episode while the next-episode countdown was showing no longer leaves the countdown stuck on screen.
- Turning on "A/V Sync Adjustment" now works in the player: the sync button appears and your saved offsets are applied.
- A combined source with two categories of the same name (for example "Sports" and "SPORTS") no longer crashes the category list, and both categories can be opened.
- The preview in the TV guide no longer keeps playing after you leave the app.
- In a combined source, channels from different providers no longer show each other's programmes, and search, record and reminders use the right one.
- The TV guide opens faster and uses less memory on All Channels and large categories.
- With a free Highlightly key the sports hub used up the daily request limit within minutes. It now asks far less often, so it keeps working through the day.
- Torrent playback no longer hangs after seeking or when a torrent is slow to start.
- Large torrent files no longer stop part way and get deleted; files that do not fit in free storage now say so before playback starts.
- The next episode from the same torrent now plays, and torrents you moved away from no longer keep downloading.
- Cancelled, deleted and finished torrent downloads now stop using the network, and queued episodes from one season pack download one after the other.
- A passing network or server error no longer deletes a half-finished download; it retries and Resume continues where it stopped.
- Movie and series pages now update Resume, progress bars and watched marks when you come back from the player.
- Filters such as Unwatched, Favorites and Top rated, and sorting by release date, now cover the whole category instead of stopping at 200 titles.
- Movie and series categories from a Stalker portal now load when opened in a combined source.
- In a combined source, adding a movie or series to a group now works for every provider, and a failed add is no longer reported as done.
- Movie and series categories hidden in a combined source can be shown again from the provider's category controls in Settings.
- Recordings could stall or have gaps when the screen was off or the TV box was in standby. The device now stays awake while a recording runs.
- Restoring a backup could turn a repeating or retried recording into one that ran for days. Recordings now come back with their own times, including from backups made earlier.
- Without the "Alarms & reminders" permission a scheduled recording could fail with no warning. The app now explains this before scheduling and offers to open the setting.
- Deleting a provider removed its recordings from the app and could leave one recording in the background. Finished recordings are now kept and can still be played and deleted.
- One press could delete a recording or end a repeating one. The app now asks first, and for a repeating recording you can cancel only the next run or the whole series.
- After a successful Sync Now or automatic refresh the provider no longer keeps showing an old error and last-synced time.
- Movies and series without a category no longer disappear when the provider's full list fails and the app loads them category by category.
- A renewed or expired subscription now shows up after a sync without editing the provider, and Home warns when the account is expired, disabled or about to end.
- Adding an expired or banned account now says so instead of saving an empty source, and the account stays marked as such.
- A series the provider uploaded again with fewer episodes now shows the new episodes instead of old ones that no longer play.
- Playlist entries whose links differ only in a number such as ?key=101 are now all imported instead of only the first one.
- With movie detection on, live channels such as a cinema channel are no longer moved to Movies because of their name or group.
- Changing a portal's address now takes effect. Before, the app could keep loading channels from the old server.
- On some Stalker portals Live TV stayed empty although the portal had channels. The channels now load.
- On Stalker portals, channels with their own guide id could be left without a TV guide. Their guide now loads.
- Changing the Guide source setting no longer deletes the guide matches you picked by hand. They apply again when you switch back.
- A guide match you picked or removed while the guide was updating could revert on its own. It now stays.
- On some Stalker portals the guide update never counted as done and kept repeating. It now finishes.
- On Stalker portals, updating the guide removed earlier programmes. They now stay available for catch-up.
- Opening a movie or episode you had already watched and going straight back no longer removes its watched mark.
- After a Trakt sync, a movie or episode you stopped near the end keeps its resume point instead of being marked watched.
- Incognito mode now also stops what you watch from being sent to Trakt.
- Clear Watch History no longer resets channel aspect ratios and audio delays, your default category or your recent searches.
- Restoring an older backup with Replace no longer removes the favorites, history and settings it has just restored.
- A download answered with a server error page or an empty reply now fails instead of showing as complete, and an already downloaded part is kept.
- Videos that are only offered as a stream now show a message instead of downloading a small file that does not play.
- Disabling or updating a plugin app no longer deletes its provider, favorites and history, and Deactivate now asks before removing them.
- Watching progress is now saved while a movie or episode keeps playing in the background, so resuming no longer jumps back to where you left the screen.
- Pausing or rewinding during the next-episode countdown now works with touch, picture-in-picture, headphones and calls; the next episode no longer starts while you are paused.
- Retrying a catch-up programme no longer turns it into a live stream, which could restart the replay or record it as the live channel.
- A movie or episode that the server cuts off early is no longer marked as watched; you get a Retry button and keep your place.
- When channels in split screen fail and the app has to reduce the number of running tiles, it now pauses the failed ones instead of channels that are playing.
- A split-screen tile that failed now recovers when the stream does and has a Retry button.
- Split screen now pauses other apps' music and goes quiet during calls and voice assistants.
- Catch-up now works for playlist channels that need their own user agent, referrer, cookies or decryption keys.
- Adult, locked and hidden movies and series no longer appear in the Android TV home screen recommendation rows.
- More adult categories are recognised and locked by parental control: names that adult sites use without the word "adult", names in more languages, and names with the 🔞 sign. "Adult Swim" is no longer taken for an adult category. Libraries that are already loaded are checked again once after updating, so a provider does not have to be added again.
- Home now shows locked movies, series and channels as "Locked", without their poster or name, like Search does. Before, their posters were shown and only opening one asked for the PIN.
- The Android TV home screen no longer shows adult titles and channels, at any parental control level, also when it is off. The title, category and genre are checked too, in case the provider did not mark something as adult. This covers Continue watching, the recommendation rows, favorites and the TV's Live Channels app.
- The "Recommended Movies" and "Fresh Series" rows on the Android TV home screen are now off by default. Turn them on in Settings > App & Remote > Home & navigation > "Suggestions on the TV home screen". Cards an earlier version left there are removed after updating.
- After leaving the app or letting the TV sleep, the player asks for the PIN again before opening a locked channel; the channel already playing carries on.
- Hidden channels no longer show in Favorites, Recent, custom groups or Home rows, and hiding or unhiding a channel with several qualities now works in one go.
- Categories hidden in a combined source, or on one of its providers, no longer come back in Movies and Series, and the All count matches the titles shown.
- Entering the PIN for a locked category in a combined source now unlocks that category and its titles.
- In a combined Live TV source, adding a channel to another provider's group no longer claims success when nothing was added; only groups that can take the channel are offered.
- Cancelling the PIN dialog for locking or unlocking a Live TV category no longer changes it the next time a PIN is entered.
- When a Live TV preview cannot start, the previous channel stops instead of playing on under the new channel's name.
- Replacing a conflicting recording now cancels only as many recordings as needed, keeps repeating recordings going, and lists only what will really be cancelled.
- A scheduled recording that cannot start at once, for example because the network or a network share is not ready yet, is now tried again for several minutes instead of failing immediately.
- A recording stopped before anything was received now shows as failed instead of an empty completed file, and one that was cut off (for example by a power cut) now says that it was interrupted.
- Two programmes that follow each other can now both be recorded with extra minutes before and after, even with only one connection; the extra minutes are shortened where the two meet.
- Recordings no longer fail when the provider's stream link expires or is changed; the app fetches a new link and carries on.
- Recordings of some streams no longer repeat the same few seconds over and over and grow far too large.
- Recording the channel you are watching no longer stays empty, or stops growing, on providers that send the stream to another server. The recording now follows the stream to its new address, also after the player reconnects (#300).
- Recording a channel you are not watching no longer opens a new session with the provider every few seconds. On accounts with one connection this made the provider refuse parts of the recording (#300).
- A recording of the channel you are watching goes on after the picture quality changes, and after you jump back to live. On channels with a long live window it stopped growing. It also no longer loses or repeats a few seconds around the change.
- Recording the channel you are watching no longer keeps a processor core busy the whole time. On weak devices this could slow down playback.
- Pausing the channel you are recording no longer leaves a gap in the recording of up to a minute or more. The recording gets what the paused player does not load by itself; on MPEG-TS channels up to about five seconds can be missing where it takes over. If the provider refuses the recording a connection of its own, it carries on when you press play (#300).
- Recording an MPEG-TS channel you are watching no longer fails with "The recording destination could not keep up with live playback" when the player catches up after a pause or a slow moment (#300).
- Pausing a live MPEG-TS channel several times in a short while no longer ends in "Playback Error" when the provider drops the connection during a pause. The app now reconnects after every pause (#300).
- A recording that receives nothing no longer shows as running until its scheduled end. If the channel you are watching gives it nothing for a minute, it uses its own connection. If nothing at all has arrived after 30 minutes, it is marked as failed and you get a notification. A web page or message that the provider sends instead of video no longer counts as a recording (#300).
- Deleting a recording while its drive or network share is unavailable used to say it was deleted and leave the file behind; now the app says the file could not be reached and lets you keep the entry or remove it from the list only.
- "External player" could open StreamVault again instead of another app. It now only offers other players, and plays inside the app when there is none.
- Opening a live channel from the preview played it inside the app even with "External player" or "Ask every time" selected. The setting is now followed.
- With an external player, protected streams showed a black picture and channels needing special request headers were refused. Protected streams now play in the app, and headers and title are passed to the other player.
- Coming back from an external player left a black screen that did not respond to Play. You now return to where you opened the video from.
- Channels whose audio the device cannot decode failed and reloaded on every visit. The player now remembers the working audio decoder.
- On live TV the audio language you picked went back to the default after a reconnect or a playback setting change. It now stays until you change channel.
- Arabic, Hebrew, Cyrillic, Greek and other subtitle files saved in an older encoding showed as garbled symbols. They now display correctly.
- When a catch-up programme ended the picture froze. Playback now continues with the next programme or returns to live.
- During background playback a longer phone call removed the notification and audio could stall after the call. Background playback now stays ready through calls.
- After a network outage the player kept showing the error until you pressed Retry. It now tries again by itself when the network is back.
- Some Stalker channels that only worked on a set-top box failed to play because the app did not ask the portal for a playback link. It asks now.
- Some Stalker channels did not play when the portal passed the stream on to another server. That server now receives the correct address.
- When a Stalker stream failed or you switched back to a channel, retrying could reuse a link that no longer worked. A retry now asks the portal for a new one.
- Replay on Stalker channels could offer programmes the portal had already deleted. It now follows the number of days the portal keeps, from the next channel sync.
- Opening a Stalker category while its preview was still loading could show nothing or a spinner that never stopped. The category now loads.
- On Stalker portals a PIN lock on a Series category could disappear after new titles were indexed. The lock and the category's position now stay.
- A Stalker portal that briefly returned no categories no longer removes your movie and series categories and their locks.
- A single broken title on an Xtream panel no longer makes movie and series updates slow or stop them.
- Catch-up now works when a live stream format is forced to HLS or MPEG-TS.
- A server asking for a long pause no longer leaves syncing spinning for hours; you see how long is left, and Sync now tries again at once.
- Catch-up now works for playlists that set it once for the whole list or use tvg-rec.
- Deleting the provider you were using now switches to another one instead of leaving the screens empty.
- Servers on your own network can be reached by name again when a custom secure DNS server is set.
- After Quick Connect failed or timed out, its code no longer stays on screen and Cancel stops the sign-in that is actually running.
- Quick Connect can now sign you back into a saved Jellyfin account, including from the edit screen.
- Editing a playlist provider with a get.php link no longer changes it into a different kind of provider.
- A channel matched by hand to a guide source that you turn off or remove now uses another guide instead of old data; the match returns when the source does.
- "+1" channels no longer get the guide of the channel without the delay, and names with "+" now match names that spell out "Plus".
- Channels matched to an extra guide source that has no listings for them now use another source or your provider's guide instead of showing nothing.
- With a guide time shift set, programmes loaded on the spot now show the shifted times right away instead of jumping a little later.
- Very large guide files now keep the listings for your own channels, wherever they are in the file.
- When a guide address has listings but none match your channels, the app now says so, with the number of programmes skipped, instead of calling the guide empty.
- On a phone, the names of guide sources in the TV Guide settings are readable again; the buttons now sit below them.
- For a playlist that still has its own guide address from an older version or a backup, that guide now comes before the one named in the playlist. The playlist's guide still fills in the channels it does not cover.
- With BallDontLie, opening "On now" no longer hides tonight's games under "Today", and a sport with only later games no longer makes the whole list fail.
- Scores no longer disappear from every match on days with many games.
- Finished and postponed matches now stay under "Today" with their result or state instead of vanishing after half an hour, and are no longer marked LIVE.
- With football-data.org, a match in extra time or a penalty shoot-out stays live and its score keeps updating.
- With TheSportsDB, matches that ended after extra time or penalties, or were postponed or abandoned, are no longer shown as live.
- With OpenLigaDB, a postponed or delayed match is no longer shown as LIVE; it says "Started, not confirmed" until there is a result. Goals appear sooner while a match is on.
- Match cards no longer show codes such as "TIMED" or "NS"; they show "Finished", "Postponed" and so on in your language, with the match clock.
- Women's and youth matches keep their "(W)" or "(U21)" marker and no longer get the senior match's score.
- Repeats marked in German, French, Spanish, Arabic and other languages are no longer listed as live matches.
- Matches that only a score service knows about now show their start time instead of an invented six-hour span, and stop counting as live much sooner.
- Custom sports sources that are queried by a single date no longer show only yesterday's matches.
- After connecting Trakt, history you removed or cleared in the app, or plays you deleted on Trakt, no longer come back with the next sync.
- Movies and episodes marked watched by Trakt are no longer listed as unwatched or offered to resume when the provider gives no duration.
- Trakt watchlist, ratings, lists and sync no longer report "disconnected" or fail while the account is connected.
- Signing in to Trakt with a code no longer fails because of a brief network problem while you approve it.
- Adding or removing a favorite on the combined Movies and Series screen now updates Trakt too.
- The Android TV home screen now updates when you remove or finish a title, clear history, lock or hide a category, or switch provider.
- The Android TV "Play Next" row now shows one card per series and drops the series when its latest episode is finished.
- A title you removed from the Android TV "Play Next" row appears there again once you watch more of it.
- The guide in the TV's Live Channels app no longer runs out when the app has not been opened for a while.
- In the TV's Live Channels app, switching to a locked or unavailable channel no longer keeps the previous channel playing.
- On some HLS channels live rewind no longer stops recording after you return to live.
- Fast-forwarding near the end of paused live TV no longer jumps to live and skips what you have not watched.
- After a long pause on live TV the time behind live is shown correctly and Go to live stays available.
- Pausing live TV on MPEG-TS channels now keeps recording, so pressing Play continues where you paused instead of jumping to live.
- Pressing Home or turning the screen off no longer erases the live rewind buffer or reports low memory.
- Stremio account sync no longer overwrites an add-on you configured on this device with the account's plain version of it.
- Pasting a new configured link for a Stremio add-on no longer loses its Continue Watching and history.
- Stremio account sync no longer shows "failed" every time because of one add-on; it finishes and names the add-ons it could not add.
- Brazilian Portuguese and Chinese add-on subtitles now show their language instead of "und" and can be selected automatically.
- Pressing Retry on one add-on no longer stops the other add-ons from delivering their streams.
- Adding a title to your Library or marking it watched no longer throws the catalog back to the first page.
- The Stremio Library now opens without waiting for every add-on and keeps titles and posters when an add-on is offline.
- Stremio stream lists now show the file name, size and seeders the add-on sends, so you can tell the sources apart.
- Live translation now survives a brief service error, and switches itself off with a message if the service stays unreachable.
- Live translation on a channel with audio passthrough now tells you why there are no captions and which setting to change.
- Choosing a file or folder on a TV box without a file picker now shows a message instead of closing the app.
- With a combined source, searching in All Channels, Favorites, Recent or a group now filters the list instead of doing nothing.
- With a combined source, hiding a channel or category, removing or clearing recent channels, locking a category and setting a default category now work.
- With quality grouping on, a favorite, group member or recent channel is still recognised and can be removed after you switch to another quality.
- Leaving reorder mode no longer drops the favorite stars and the current programme from the channel list.
- Hidden channels can now be brought back from a category's options, even when the Quick filters button is turned off.
- Coming back to Live TV from the Guide or Multi-view no longer jumps back to an older category.
- Channel up/down and the player's channel list now follow the same order as the Live list when only some channels have numbers.
- A guide filter no longer says there are no channels just because the first 60 channels do not match.
- Searching the guide by channel name no longer shows "No schedule" for channels whose guide comes from an external XMLTV source.
- Changing a channel's guide match no longer sends the guide back to the first rows.
- When the guide updates, the highlight now stays on the programme you selected instead of moving to another one.
- The guide now remembers the "Favorites only" filter when you leave and open it again.
- The series page no longer offers to resume an old half-watched episode after you have finished later ones.
- An open series page no longer jumps back to a loading screen, losing your season and focus, when a sync finishes in the background.
- Sorting by rating no longer hides movies and series that have no rating; they are listed after the rated ones.
- Sorting by release date in Favorites, groups, Trakt lists, combined sources and unified VOD no longer puts titles without a date first.
- The "Browse all" count in Movies and Series no longer includes titles from hidden categories.
- Searching Movies or Series in a combined source no longer mixes two providers' categories in one row or opens empty rows.
- Going back from a movie or series page no longer drops the lower category rows and throws you higher up the Movies or Series screen.
- An open movie or series category now updates after you watch something or change the catalog, for example "Unwatched" drops a film you finished.
- The "Resume" and "Unwatched" filters in Favorites, groups, Trakt lists and unified VOD now treat series correctly, for example a show with one watched episode stays under "Unwatched".
- In unified VOD, sorting or filtering a large category now shows the titles loaded so far instead of a spinner that may never end.
- Reordering Favorites in a combined source now shows and saves the favorites of all its providers, not only the first one.
- On phones, movie and series pages now show "Also on" so you can open the same title from another provider in a combined source.
- When the TV cannot play a stream your phone converted for it, the app now tells you and continues on the phone instead of leaving both silent.
- When the TV can no longer read a stream your phone converts for it, for example after you leave home, the phone now stops downloading it after a few minutes.
- A converted live channel no longer freezes on the TV when the source restarts in the middle of the stream.
- Seeking on the TV in a converted movie no longer sometimes stops the conversion or shows the wrong part.
- Locking the phone right after choosing the TV no longer stops a cast that needs the phone to convert the audio.
- While your phone converts a cast, recordings now respect your account's connection limit, downloads pause if you chose to pause them during playback, and opening another title sends it to the TV.
- Changing channel while a cast is still starting no longer plays on the phone and the TV at once, and stopping or a failed cast brings playback back to the phone.
- Starting a catch-up programme or another stream while casting now plays it on the TV instead of starting it on the phone as well.
- Watch progress from the TV is now kept when you close the player or open another title while casting.
- Tapping the Cast notification now opens a full remote control for the TV; before, that screen was missing from the app.
- Casting from a movie or episode page now converts audio your TV cannot play, and remembers how far you watched.
- With live rewind on, opening a channel from its preview no longer keeps a second connection to your provider that reconnects every second or so.
- Restoring a backup file during setup now works on TV boxes without a file picker: you choose from the backups StreamVault finds, or browse for one.
- After restoring a backup, movie and episode cards show your progress right away and the Unwatched filter no longer lists titles you have watched.
- A device whose clock is slow or fast no longer loses its own newer watch progress when it syncs through Google Drive.
- When the TV restore list cannot show an older backup, for example after reinstalling, the app now says why and lets you browse for the file.
- Importing the same backup again while an earlier restore is still waiting for a sync now restores everything again, including providers you deleted in between.
- Google Drive problems now show a clear message in your language instead of an internal code, and a full Drive is reported as such.
- Adult categories named in Russian, Arabic, Hebrew, Greek, Chinese, Korean and other languages are now recognised and locked by parental control after the next refresh.
- Restoring a backup with Replace now asks for the parental PIN, so locks can no longer be removed without it.
- Removed the "Load entire VOD category on open" setting, which had no effect.
- Leaving the M3U catch-up query format empty now really turns that fallback off.
- Ordering channels from your phone now shows a reachable address while a VPN is on.
- Pressing Back after adding a provider from an opened playlist file no longer shows the setup form again.
- On phones and tablets, tapping a title or a blank spot inside a dialog no longer closes it and throws away what you typed.
- Coming back to Settings, Search or Live TV no longer reopens the backup import, restores the old voice search or jumps back to the category you first opened.
- If there was no favourite or last watched channel to open at start, the player no longer opens by itself later, for example while you are changing Settings.
- On Android 16, Back works again in the category and channel order editors, in reorder mode and in TV text fields, instead of doing nothing or dropping the unsaved order.
- On phones, double-tap to skip, swipes for seeking, channels, brightness and volume, pinch and hold for 2x now also work while the player controls are showing.
- With the screen locked on a phone, Back and on-screen prompts no longer do anything by accident and turning the phone no longer unlocks it.
- In right-to-left languages, Left and Right now move posters, the live rewind bar and the text size slider in the direction you press.
- Beta builds no longer offer (or download again) the version that is already installed.
- Several texts that stayed English in every language (adding an Xtream provider, recording errors, torrent notification, Drive restore, fast retry setting) are now translated.
- Corrected many short button and menu labels that had the wrong meaning in various languages, such as Play, Clear, Live, Guide, Cast, Home, Series and Move up/down.
- Channels that send sound separately from the picture could be recorded without any sound and still show as completed; the recording now fails right away and says why.
- On FAT32 USB drives, a recording that reached 4 GB was marked as failed for an unknown reason; it is now kept, and the app tells you the drive's file size limit was reached.
- Recordings saved to a network share could not be skipped through, showed no length and did not resume; on Android 8 and later they now play like local recordings.
- A playlist added by a plugin came back and became the active source on every start after you deleted it; deleting it now turns the plugin off instead.
- Pressing Download again on a movie or episode queued and stored a second full copy; the app now tells you it is already in your downloads.
- With a proxy or torrent plugin, changing channels in the preview or after opening one from the preview left sessions running in the plugin; they are now stopped.
- A plugin that was slow to start was silently skipped and playback failed with an unrelated error; the app now waits longer, remembers what the plugin plays, and says when it did not answer.
- "Test connection" and other plugin actions used the old settings and threw away what you had typed; your changes are now saved first and kept.
- Downloads now say why they failed or paused (storage full, access refused, file not found and more), and you get a notification when one finishes or fails.
- Watching through Android TV Live Channels now recovers from repeated stream drops and short network errors instead of showing the channel as unavailable until you retune.
- Renaming a stream in your own playlist no longer turns it into a new channel that loses its hidden state, custom order and guide choice.
- Downloading a playlist movie that needs its own headers now works, and a DRM-protected one says why it cannot be downloaded.
- Playlist items moved to Series keep their headers and DRM, so they still play and download; items moved earlier recover with the next playlist refresh.
- Searching in Arabic, Greek, Cyrillic or Hebrew now finds titles spelled with or without accents and marks, also when an exact match exists.
- A movie or series merged in the combined "All" view now lists its other copies under "Also on", even when they are named differently.
- With a combined source, the Movies and Series tabs now appear whenever one of its providers has that section, and are hidden when none has.
- Guide search now finds programmes and guide channels whatever the letter case, also in Cyrillic, Greek and accented text.
- If the app's data file gets damaged, a copy is now kept and a message tells you to import a backup, instead of the app silently starting empty.
- Adding a provider you already have no longer resets its advanced settings or turns switched-off sections back on; only what you fill in changes.
- The featured card on Movies and Series no longer stalls or crashes on very large libraries when set to Recently added, Latest release, Random or For you.
- Typing in the Multiview channel picker no longer lags with very large channel lists.
- Search now shows movies and series that a Stalker portal finds on its server, even before the app has indexed them.
- Hiding categories or channels no longer makes Search show only a few results, or none, when more visible matches exist.
- Search results now show which items are favorites, and you can remove a favorite from there.
- Locking a category or adding a favorite now updates the search results you are looking at, without moving them.
- With grouped channels, searching for one version of a channel (for example its 4K feed) now finds the channel.
- Home now updates right away after you turn Movies or Series off for a provider or change the members of a combined source.
- Recent channels no longer shrink or disappear after you watch movies or episodes.
- Sports no longer lists the same match twice when the guide and the score provider write a team's name differently.
- Sports now tells you when your sports provider rejects the key, hits its request limit or cannot be reached.
- When Movies, Series or a title's page fails to load you can now press Retry instead of leaving and coming back.
- An empty Movies or Series page now shows that the import is still running, or gives you a button to refresh or add a provider.
- Playing a partly captured recording stored on a network share now works after it failed or was cancelled.
- Scheduling a long recording is no longer refused when earlier recordings in that time run one after another and a slot stays free.
- Scheduling the same programme a second time no longer creates a duplicate recording.
- "Record on Wi-Fi only" now also applies to Record now, which tells you why it did not start.
- Reminder and recording problems are no longer shown in English in other languages, and a full connection limit now offers to replace a recording.
- Turning a recurring recording back on after a break now schedules the next airing instead of reporting a failure.
- The guide now tells you when a programme reminder could not be set or removed.
- Casting with audio conversion is less likely to stall or drop with the phone's screen off on Android 10 to 13.
- A live channel cast with converted audio can now be paused on the TV for longer without losing its place.
- Casting a file with 88.2 to 192 kHz audio now sends the sound instead of playing without it.
- The live rewind settings now say that on DASH channels rewind uses a second provider connection and extra data.
- Downloads you or Android stopped no longer start again by themselves; press Resume to continue them.
- A resumed download no longer joins the old start to a different file the provider has since put in its place.
- "Pause downloads while playing" now also pauses them in multiview, and playing a downloaded file no longer holds the queue.
- The Downloads screen now marks files that are missing, says when a file could not be deleted and shows the free space.
- A rare timing problem that could leave every queued download stuck is fixed.
- The message for an empty required plugin setting now appears in your language.
- Downloads of unknown size now show a moving bar and the amount downloaded instead of staying at 0%.
- Opening a playlist from a file manager no longer lands in backup restore, and unsupported files get a clear message.
- Downloads and plugin installs no longer fail on devices whose external storage is not available.
- Hiding or locking a channel updates Live Channels again after the provider chosen for it has been deleted.
- StreamVault no longer lists itself in the device's global search, where it could never show results.
- Turning on background playback now asks for the notification permission, so the playback controls show.
- In Live TV, a short pause to buffer no longer looks like the channel is being tuned again.
- Updating the Live TV guide for very large channel lists uses much less memory on TV boxes.
- Channels that need a plugin now play from Live Channels as they do in the app.
- Sound the device can play beyond its advertised limits, such as some multichannel audio, is no longer reported as unsupported or missing from the audio menu.
- Forced subtitles for foreign dialogue now show even when the video has no track in your saved subtitle language.
- Changing a playback setting while watching live TV no longer restarts the channel well behind live.
- What the player learns about a live channel (buffering and audio decoding) is now remembered even when the provider gives it a new address on every start.
- A stream that recovers from an error just after you leave the app no longer starts playing in the background, unless background playback is on.
- "Open in external player" now closes the stream in StreamVault first, so providers that allow one connection no longer refuse the other app.
- Channels, movies and episodes opened in an external player now appear in your watch history and recent channels.
- If switching a channel's quality or format fails, you now get a message, the screen keeps showing what is playing, and the broken version is not saved as your choice.
- Switching channels with live translation on no longer leaves sessions open on the translation service.
- Closing the Picture-in-Picture window now stops playback, also when background playback is on.
- Starting a movie or episode no longer sometimes shows "Channel not found" over it.
- Casting an episode you already finished now starts it from the beginning.
- Changing the speed while watching one video no longer changes your "Default Playback Speed" for all videos.
- Installed video players that were reported as "not found" or missing from the chooser are now offered.
- An outdated guide file from the server no longer replaces a guide that still shows current and upcoming programmes.
- A guide download that stops part way no longer removes the later days of the programme guide, and is downloaded again on the next refresh.
- A guide you add without choosing a timezone now loads even if its times have no timezone; they are read as UTC.
- The last programme before midnight, and programmes with a broken end time, are no longer missing from the guide.
- Programme pictures in the guide are no longer replaced by rating or actor icons.
- Guide titles in Hebrew and Indonesian are now preferred on devices set to those languages.
- Guide channels listed under several names are now matched to your channels by any of them, after the guide's next refresh.
- Channels of a category you show again now have their external guide straight away.
- A guide channel you picked by hand is kept when your provider briefly drops a channel and adds it back.
- Home no longer fails on older Android when about a thousand or more movie or series categories are hidden.
- Refreshing a large Jellyfin series library is much faster.
- With a combined source, the featured title on Movies and Series now comes from that source and skips the categories hidden there.
- "Recent activity" sorting of Series in a combined source now shows recently watched series first instead of A to Z.
- Search now finds names such as C+, M+ or E!.
- The Live TV channel search now works with a single Chinese, Japanese or Korean character.
- A new playlist that failed to load no longer leaves a broken provider in your list.
- A playlist link with an empty option after "|" now plays, keeping its other options.
- Adding a stream link as an M3U playlist no longer creates channels out of video segments; the app now tells you to use Single stream.
- Channels in a playlist behind a redirect or short link now play when the playlist uses relative addresses.
- Single stream links with a username and password, an underscore in the server name or unusual characters now play with the headers you entered.
- A very long cookie or other header is now kept when you save a stream to a playlist.
- Refreshing a playlist now shows that it is running and applies restored favorites and history straight away.
- When your provider gives a movie or series ID to a different title, the old plot, cast and artwork are no longer shown for it.
- Accounts that never expire are now shown as having no expiry instead of "unknown".
- Series with many episodes now load on slow servers instead of failing after a few seconds.
- Channels without a category no longer disappear when a large playlist is synced category by category.
- A very busy match day no longer makes the whole sports list fail to load.
- A channel you picked for a match is no longer forgotten when the guide shifts the start time.
- Baseball and cricket standings no longer show last year's table in spring and summer.
- Scores now show for every listed game, not only the first few of each sport.
- Abandoned matches are now shown as cancelled instead of finished.
- Adding a server that only works over https no longer fails when the address is typed without "https://".
- A Jellyfin address copied from the browser's address bar now works.
- Jellyfin users without a password can now be added, and passwords that start or end with a space work.
- Changing the Jellyfin user or server now asks for the password again instead of silently staying signed in as the old account.
- A short Wi-Fi drop no longer cancels Jellyfin Quick Connect while you are typing the code.
- Restoring a backup made by a newer app version now says the version is not supported.
- History restored from a backup after "Clear history" now also comes back on your other synced devices.
- A backup no longer fails because one locked episode has lost its series.
- The "auto-hide categories" switch, which did nothing on phones, is no longer shown there.
- Turning off name-based adult detection now also applies when opening a title, and tells you to refresh the provider.
- If the settings file is damaged and everything goes back to defaults, the app now tells you instead of doing it silently.
- Deleting a provider now also removes its saved settings.
- Removed two hidden settings that had no effect; older backups still restore as before.
- Protected downloads and recordings now need the parental PIN to play, and are hidden when adult content is set to hidden.
- In the TV guide, unlocking a category now opens its channels without asking for the PIN again.
- Home no longer hides titles such as "Sex Education" or "Young Adult" just because of their name.
- The parental PIN dialog in Settings now keeps working after the screen is rotated.
- You can now remove the parental PIN after entering it; this turns parental control off.
- Dates, times and numbers now follow your country again (for example day before month in British English) instead of the default country of the language.
- Devices set to Serbian in Latin script now show the app in Croatian, in Latin letters, instead of Serbian Cyrillic.
- On Android 13 and newer, the language picked in Android's app settings and the one picked inside the app now stay the same.
- Quotation marks around titles and names in messages are shown again.
- Backup, sync, update-check and provider check times and the Stremio guide now follow your 12-hour or 24-hour clock setting.
- The Live TV sync option and the recording storage status now say the right thing in all languages.
- The message after a Trakt import now words the number of items correctly in Arabic, Czech, Polish, Russian, Ukrainian and other languages.
- Many counts of channels, items, days, downloads and similar now use the correct singular and plural forms.
- A remote colour button set to favourite or lock can now undo what it just did without moving focus away first.
- "Lock Group" is no longer offered for All Channels, Favorites, Recent or custom groups, where it said "locked" but locked nothing.
- Searching categories by the name shown on screen, for example a translated "All Channels", no longer finds nothing or empties the Live TV channel list.
- Channel numbers shown while searching in Live TV now match the numbers the player uses, so typing a number tunes the channel you saw.
- "Now playing" in Live TV fills in within a few minutes when the guide finishes downloading, instead of staying empty for up to an hour.
- A Live TV preview you return to from full screen now shows buffering and errors correctly, and no longer stops after you zapped to a channel outside the loaded list.
- An open category in a combined playlist now shows the channels of a newly added source without having to leave the category and come back.
- "Single stream" is now available in the Live TV source list on phones, as it already was on TV.
- The channel count above the Live TV list no longer includes hidden channels once the whole category has loaded.
- The guide's "Archive Ready" filter no longer lists programmes that have not aired, and "At Selected Time" keeps up with the clock while the guide follows the present.
- When adjusting an EPG match with several guide sources, every source now appears in the list, and a shortened list says to type more.
- "Adjust EPG match" is no longer offered for providers whose guide source setting would ignore the chosen match.
- "Favorites only" in the guide now works when a custom group is selected.
- "Retry" on a Live TV category loading error now tries again instead of doing nothing.
- Creating, renaming or deleting a group no longer claims success when it failed.
- Home is no longer blank when there is nothing to show yet; it offers to open Live TV or to customise Home.
- The menu on a recent channel on Home now offers to remove it from favorites for every favorite channel, not only those shown on Home.
- Pinning two categories with the same name now shows both rows on Home.
- Turning off portal search now also applies to the main Search screen.
- Searching inside the Live TV, Movies and Series lists now finds names such as C+, M+ or E!.
- The Stremio add-on directory and guide now offer Retry when loading fails, instead of also saying nothing was found.
- Adding a provider from a phone now shows the time left, and says clearly when there is no local network or the QR code has expired.
- Multi-view, Plugins, Home sync warnings and portal search now show errors in your language instead of technical English text.
- Sliding your finger while holding for 2x speed no longer seeks, changes channel or changes volume or brightness.
- When you play a single stream on a phone, the swipe and picture-in-picture buttons for changing channel no longer show, since there is no other channel.
- In Arabic, Hebrew and other right-to-left languages, swiping or double tapping the video now seeks in the same direction as the seek bar.
- Swiping up to raise the volume on a phone now also turns off the player's mute.
- The Stop button on a remote now stops playback even when the controls or a panel are open.
- With TalkBack on, player controls no longer disappear while you are still using them, and the system's time-to-take-action setting is respected.
- Multi-view now leaves room for a running recording within your provider's connection limit, and the held tile says a recording is using the connection.
- A movie or series with several versions now shows the same favorite heart on its page as in the list, and removing it there removes it everywhere.
- When switching to another version of a movie fails, you now get a message and the app no longer preselects the broken version next time.
- The Trailer button now shows a message if nothing on your device can open it, and no longer appears for broken trailer values.
- If your start screen is Stremio add-ons, pressing Back no longer closes the app without warning.
- Going back no longer lands on Live TV or the Guide after your provider's section has been turned off.
- After first setting up the app, opening it from a search or a file no longer adds an extra Home screen to go back through.
- A torrent paused for more than 30 minutes is now kept for up to 12 hours, so you can resume it after a long break.
- Retry on a torrent that found no peers or timed out now really tries again instead of failing at once.
- Stremio shows now open on Season 1 instead of Specials, and extra videos without a season appear under "Other".
- You can now load .vtt, .ass and .ssa subtitle files from your device, not only .srt.
- Add-on subtitles in WebVTT or ASS format now show even when their address has no file ending, and you get a message when a subtitle cannot be loaded.
- Online subtitle search now finds specials and titles that carry a provider tag such as "EN - " or "|FR|".
- When your OpenSubtitles daily download limit is used up you now get a clear message instead of an HTTP error.
- Searching with the Unwatched filter no longer hides a series just because you finished one of its episodes.
- The unwatched episode count of a series with several versions no longer includes episodes you already watched.
- A title you finish is now recorded on Trakt even if Trakt could not be reached when you started it.
- Trakt now says when your watchlist or list is full, and a temporary block no longer signs you out.
- The webhook guide now matches the stop reasons and retry limits the app actually uses.
- A channel, movie or series that your provider moves into a locked category is now locked at the next refresh.
- A locked category no longer loses its lock when your provider's category list comes back shorter than before.
- On Stalker portals, series listed among the films of a locked category are now locked when the catalogue is indexed.
- A catalogue update that was stopped with the app no longer keeps showing as syncing.
- A refresh that fails because the playlist is empty now says so, instead of only reporting that the refresh failed.
- You can now add a Stalker portal that offers only series.
- A Stalker portal now signs in again after its serial number or device IDs change, instead of reusing the old session.
- After you edit a Stalker portal, the next update tries fast channel loading again instead of relying on what the old settings could do.
- Favourites and watch history are no longer moved to a different stream when two links differ only in a short value such as key=101.
- On Stalker portals, opening a screen no longer waits behind background loading that had already asked for the same page.
- The warning that indexing only partly completed is now shown in your language.
- A series that the provider replaced with another one under the same number no longer shows the old description and cast.
- Exporting a backup no longer fails when an old guide match or guide assignment points at a guide source that was deleted.
- Catch-up on a Stalker portal now finds the portal's recording also when a guide time shift is set.
- Stalker portals whose guide is read channel by channel no longer lose it just because one channel has none.
- A channel no longer shows the logo of a hand-picked guide match while the guide source setting ignores that match.
- The last guide error in Settings is now shown in your language instead of an internal code and English text.
- Refreshing only Live TV of a playlist now also picks up changes to the guide addresses in the playlist header.
- A server can no longer put guide downloads on hold for more than an hour.
- Searching the guide now finds titles with and without accents.
- Returning to the guide after Android closed the app in the background no longer reopens the programme you came in with.
- The guide no longer keeps showing a preview error after the preview has started playing again.
- Sports scores no longer all disappear because one game has a date but no start time.
- On very busy days BallDontLie games are shown instead of failing with a "response too large" error.
- "On now" no longer contacts football-data.org every minute, so its request limit lasts longer.
- Channels showing a women's, youth or reserve match are no longer suggested for the senior team's match.
- Importing an older backup with "Keep existing" no longer replaces your hidden channels, hidden categories or split-screen presets; it adds what is missing.
- Importing a backup no longer wipes the aspect ratio and audio delay you saved per channel: "Keep existing" keeps yours, and "Replace" only touches the providers in the backup.
- Importing a backup with "Keep existing" no longer overwrites the playback quality limits you set for channels, films, series and providers.
- Restoring an older backup with "Replace" no longer removes your empty custom groups.
- Categories you hid in a combined source's Movies and Series are now backed up and restored.
- The default category you chose in a combined source is now backed up and restored.
- Deleting a combined source now also removes its pinned categories and category sort order.
- Finishing a restore on a large catalog now needs much less memory, so it is less likely to run out on TV boxes.
- If adding a favorite fails, you now get a message instead of it silently not being saved.
- Removing a favorite from Search now also works when it was saved on another version of the channel or title.
- Reordering favorites no longer disturbs the position of hidden ones.
- Trakt history upload no longer gets stuck on titles that Trakt does not know.
- A change in your Stremio account no longer rolls a title back to an older playback position.
- Opening a watched title and backing out no longer adds it to the TV's Watch Next row.
- Titles you removed from history no longer come back from Trakt after about three months.
- A title you removed from history no longer comes back from Trakt through another provider.
- In Movies and Series, changing the filter or the sorting of an empty group no longer leaves a loading sign on the screen for good.
- The "Resume" filter no longer shows movies and series you already finished or marked watched.
- Stopping one scheduled airing of a repeating recording no longer ends the whole series.
- A recording cut off in its last minute is now kept as a finished recording instead of showing as failed.
- A recording scheduled with "Replace" can no longer be left half saved if the app closes at that moment.
- Setting a daily or weekly recording for a programme that was already set to record no longer records it twice.
- "Retry" on a failed recording now says so right away when the connection limit or another recording is in the way.
- When the player cannot start or schedule a recording because of the connection limit or another recording, it now says so.
- Resuming a download no longer throws away the part already downloaded when the server gives an odd answer.
- When a download has to start over, the next one in the queue now waits until it has fully finished.
- In the Android Live TV app, radio and other audio-only channels no longer show "tuning" each time they buffer.
- Changing torrent channels very quickly in the Android Live TV app can no longer leave a torrent running in the background.
- Updating a plugin that renamed its internal service no longer adds its provider a second time.
- Plugin settings now reject numbers outside the allowed range and show which range is allowed.
- A Stremio library title that none of your add-ons can open no longer makes every sync report an error.
- After you change an add-on's address, titles synced from your Stremio account stay with that add-on.
- When casting, pressing Play after the TV reached the end of a video now starts it again from the beginning instead of doing nothing.
- When casting, the "stop playback" timer now pauses the TV too instead of letting it play on.
- A sleep timer that ran out while a stream was still loading in the background no longer lets it start playing when you return to the app.
- Pausing live TV on an HLS channel that is being recorded no longer opens a second connection to your provider.
- Live rewind on HLS channels no longer stops filling after your provider renews the stream's access token.
- When rewind has to be dropped because the device is low on memory, a message now explains why a paused channel is back at live.
- Live translation now works on channels whose audio is decoded in high-precision (float) form, instead of staying silent.
- HLS and DASH movies and episodes no longer jump back to the start when the player has to reload the stream.
- Streams that need a proxy or "allow invalid certificates" now play inside the app, with a message, instead of being sent to an external player that cannot use those settings.
- The Stop key on a remote or keyboard now closes the player even when nothing on screen is selected, instead of only pausing.
- In a combined source, filtered Movies and Series lists keep the chosen order and no longer reshuffle on "Load more".
- In Movies and Series, a search with most categories hidden now keeps loading the visible matches instead of stopping early.
- A paused live channel with rewind on no longer keeps downloading for long after you leave the app; it stops after about five minutes and keeps what it had buffered.
- On some live channels with rewind on, pressing Go to live no longer ends in a playback error.
- A Stalker portal that changes how it lists films and series no longer removes the parental locks on those categories.
- A recording that was cut off and cannot continue because storage is full is now kept as a finished recording instead of showing as failed.
- Linking a Stremio account no longer unmarks episodes you had watched on this device or in the account.
- On portals with one combined movies and series screen, locked and adult categories and titles opened without the parental PIN. They now ask for it.
- The "Related" row on a movie page, and the copies of a movie or series from other providers, opened locked and adult titles without the parental PIN. They now ask for it, and at Private and Hidden "Related" no longer lists them.
- Switching to another version of a movie or series that is locked or adult now asks for the parental PIN.
- A series page could play episodes taken from a locked or adult version of the series without the parental PIN. It now asks for it.
- Starting on your last watched channel, and the recent channels offered in split screen, now still work after you have watched several movies or episodes.
- Locking a category from Live TV or Search now takes effect at once, also if you had entered the PIN for it earlier.
- In a combined source with the strictest parental setting, a category no longer takes over the saved order and settings of a hidden category with the same name.
- Xtream and Stalker channels without catch-up are no longer marked or read out as "Catch-up available".
- The player no longer offers a Catch-up button on channels your provider says have no archive.
- A locked category in a combined source now opens with your PIN, for all of its providers.
- Opening a category of a combined source from another screen now shows that category, not the default one.
- A series page now opens on the season you are watching instead of always on the first season.
- Recommended movies now follow what you watched and how movies are rated, instead of mostly how new they are.
- Search no longer keeps saying that the search index is being built after a refresh that finished with warnings.
- After changing the app language, labels on Home, Movies, Series, Live TV and the Guide now change straight away.
- When a new group cannot be created on the video library screen, you now see a message in your language instead of a technical error.
- Retry, and the automatic retry after a network outage, now carry on where a film or replay was, instead of asking to resume or starting again from the beginning.
- After Android has closed the app in the background, coming back to a locked channel now asks for the PIN again instead of playing it straight away.
- Leaving or switching away from a video that had not really started no longer resets its saved resume position.
- Webhooks no longer report a film or episode as completed when the server cut it off early; it is reported as stopped by an error.
- On Android 16, Back on the "Resume?" question now behaves as it does elsewhere in the player, including asking before closing if you turned that on.
- A plugin's stream started by the Live TV preview is now ended properly when the channel opens full screen on Fire TV or in another player app.
- Picking another quality or stream format and then leaving the app at once no longer starts the channel playing in the background.
- A backup version of a channel that does not work is no longer remembered as your preferred one, and the player now says when it cannot open it.
- Stremio titles and catch-up programmes opened in another player app now show up in your watch history and recent channels.
- A single stream from a server whose name contains an underscore now shows that name.
- A split screen tile that fails while playing now explains why in your language instead of showing technical English text.
- Split screen now keeps to the connection limit of Stalker portals that allow more than one stream.
- In a combined source, hiding movie or series categories no longer makes search show fewer results than there are.
- With locked content hidden, Home and the Movies and Series rows are filled with visible titles again, and their counts no longer include hidden ones.
- In a combined guide, entering the PIN now unlocks every category behind a merged one, not only the last of each provider.
- A series with several versions no longer counts an episode as unwatched after you watched it in another version.
- When a group cannot be created on Movies or Series, a translated message is shown instead of a technical error.
- In a combined guide, entering the PIN for a channel now unlocks its category instead of asking again each time.
- The Trakt discovery settings are translated properly, so "Trending" and "Popular" can be told apart in every language.
- Counts such as pinned channels, Trakt list items, weak guide matches and recordings no longer use wrong words in many languages.
- The "Play Catch-up" button and the "Catch-up" label no longer talk about playing a game or chasing in many languages.
- In Serbian, a few screens (TV input setup, live sports, guide time zone, the welcome screen) no longer switch to Latin script.
- The Cast button in the player is now translated in the languages that showed the English word, and the Stop Casting button reads correctly.
- More counts, such as items being removed with a provider, guide matches and installed add-ons, now read correctly in every language.
- Many wrongly translated words are corrected, for example "Seasons" of a series as seasons of the year and "live" as "alive".
- A hidden channel that groups several qualities stays hidden when your provider adds another quality. With "Raw variants" the new row shows, as before.
- Recordings and downloads of a locked or adult channel, film or series stay locked after you delete the provider they came from.
- Stalker: when a series category is built from locked films and you unlock just the series category, it now stays unlocked at the next library update. Locking the films again locks it again.
- Split screen: the channel picker opens a category, "All Channels" included, much faster on large playlists, and combined playlists no longer hold up the screen while their channels are put in order.
- Live TV: scrolling far down a long channel list no longer stalls longer at each new block of channels.
- Player: CH+ and CH- work straight away on a very large "All Channels" list, instead of only after the whole list has loaded (lists with their own sort or manual order, and combined playlists, still wait).
- Beta builds are now shrunk the same way as releases, so a problem that only shows up in a shrunk app reaches beta testers before everyone else.

## [1.3.0]

### Added
- Casting a channel or video whose audio Chromecast cannot play (MP2, DTS, and Dolby AC-3/E-AC-3) now plays with sound on the TV: your phone converts the audio to AAC and sends the TV the converted stream over your Wi-Fi, while the video passes through unchanged (H.264 and H.265). Plain MPEG-TS channels with such audio, which could not be cast at all, can now be cast this way too. The phone stops its own playback so the provider sees one connection, and shows a "Casting to…" notification with a Stop button while it converts; this uses more battery and keeps the phone warm. Settings > Playback > Audio > "Cast audio conversion" chooses Convert unsupported audio (default), Keep Dolby audio (for TVs that send Dolby to a soundbar or AV receiver) or Off, and is included in backups. If the conversion cannot start, the stream is cast as before with a warning.
- While a provider refresh runs in the background, a small "Refreshing channels", "Refreshing movies" or "Refreshing series" notice shows in the top bar on TV and phone. It is not focusable and goes away when the refresh ends (#406).
- Xtream Codes and Stalker providers can turn off Live TV, Movies, Series and the TV guide, both when adding the provider and later from Edit provider. Sections you turn off are not downloaded on any sync, their tabs, Home rows and Search results disappear, and Settings only offers sync options for the sections that are on. Turning off a section that has data asks first and then deletes that data from the device; favourites and watch history are kept, so they come back if you turn the section on again. At least one of Live TV, Movies or Series stays on, and the guide needs Live TV. Stalker portals with one combined catalogue have a single "Movies & series" switch. Providers added by scanning a QR code with a phone start with every section on. M3U playlists and Jellyfin servers are unchanged.
- Phone layout. On a phone, and on a tablet held upright, StreamVault now has its own layout in the same design as the TV app: a bottom bar with Home, Live TV and your other first tabs, a "More" sheet for the rest, and a side rail when the phone is on its side. Menus and pickers open as sheets you can swipe away, buttons and rows are sized for a finger, and nothing shows a focus ring until you connect a keyboard or controller. Android TV, and tablets held on their side, look and work as before.
- Phone layout for every screen: Home, Live TV, the Guide, Sports, Movies, Series, the movie and series pages, Search, Downloads, Extensions and the Stremio pages, Settings, the first-run screen and provider setup. Provider setup uses the right keyboard for each field, has a Paste button on address fields, supports password managers, and keeps the Login button above the keyboard.
- Phone player. Held upright, the video plays at the top with the channel list and guide (or the episode list) below it, so you can change channel without leaving the video; on its side the video fills the screen. Tap for controls, double-tap the left or right side to seek, drag sideways to scrub a movie or change channel, drag up or down on one side for brightness and on the other for volume, pinch to switch between fit and zoom, hold for 2x speed, and lock the screen against accidental touches. Picture-in-picture now has previous, play and next buttons.
- Phone playback settings in Settings > Playback > Player controls: "Rotate to landscape when playback starts", "Brightness and volume gestures", "Double-tap seek amount" (5, 10, 15 or 30 seconds) and "Reverse channel swipe". They are included in backups.
- On a phone, Live TV channel and category reordering works by touch: tap a row to pick it up, then move it with the up and down arrows.
- Long-press a Continue Watching item on Home to resume it, open its details, mark it as watched, or remove it from the row (after a confirmation). Removing a series takes the whole series off the row, and episodes you finished stay marked as watched. Long-press a Recent Channels card to open it, add or remove it from favourites, or remove it from Recent Channels. Thanks @DefiniteCoding (#393).
- Jellyfin: subtitle files stored next to a movie or episode on the server (.srt, .vtt, .ass) now appear in the subtitle menu, listed first and marked "(External)". If the server is slow or the lookup fails, playback starts as usual without them. Movies and episodes saved by older versions also play the original file, with the full duration, every audio and subtitle track, and chapters. Thanks @DefiniteCoding (#387).
- A "Show close button" option in Settings > App & Remote > Appearance & language adds a button at the end of the top bar and in Settings that closes the app. It is off by default.
- Series pages now have a Trailer button, on TV and phone, when the provider lists a trailer for the series. Like on movie pages, it opens the trailer in YouTube or the app that handles the link.
- Downloads are grouped by series: each series has its own heading with its episodes in order, and movies are listed together below (#383).
- Play on a download now opens it in StreamVault's own player instead of another video app, with resume for movies and episodes from your providers. If you chose an external player in Settings, downloads open there too (#383).
- Live TV remote settings in Settings > Live TV > Live playback & timeshift, on Android TV. Two cards, "Switch channels" and "Other keys", show what each arrow does and hold their own controls: choose whether Up and Down or Left and Right switch channels and swap that pair, then choose what each of the other two arrows does when pressed and when held (channel list, guide, last channel, category list, audio track or subtitles). For example, Right can go back to the last channel on a press and open the guide when held. The cards mirror in right-to-left languages. CH+ and CH− can be swapped on their own, and the layout is included in backups (#373).
- M3U playlists: request headers given on `#EXTHTTP:{...}` lines (for example Cookie, Origin, Referer or User-Agent) are now sent when the channel plays, as in Kodi and TiviMate. Before, they were ignored, so channels that need a cookie or origin were refused by the server. `#EXTVLCOPT:http-origin=` is now sent as the Origin header too.
- M3U playlists: `#KODIPROP:mimetype=` (for example `application/dash+xml`, `application/x-mpegURL` or `video/mp2t`) now sets the stream type, so channels whose link has no file extension open as DASH, HLS or MPEG-TS as declared. An explicit `inputstream.adaptive.manifest_type` still takes precedence.
- M3U playlists: DRM written in the newer Kodi forms now works. This covers the Kodi 22 JSON form, `#KODIPROP:inputstream.adaptive.drm={...}`, with a Widevine, PlayReady or ClearKey license URL, ClearKey keys and license request headers. `inputstream.adaptive.drm_legacy` now also accepts just the key system, taking the license from the stream. The older `license_type` and `license_key` lines still work. When a channel has more than one form, the newest one is used.
- M3U playlists: the `tvg-shift` attribute (hours, for example `+1` or `-4.5`) now moves a channel's guide. A channel such as "Eurosport +1" that shares its guide id with "Eurosport" shows the same programmes an hour later. The `#EXTM3U` line can set a default for channels without their own value, and the provider's guide time shift still applies on top.
- M3U playlists: a channel whose `group-title` lists several groups separated by semicolons (for example `group-title="Sports;HD"`) now appears in each of those groups, as in Kodi, and once in All Channels. Before, it landed in one group literally named "Sports;HD". After the next refresh, settings you made on such a combined group (hidden, locked, order) no longer apply, because that group is replaced by the separate ones.
- Secure DNS in Settings > App & Remote: send StreamVault's DNS lookups (channels, playback, artwork and add-ons) to an encrypted DNS server, for example on TVs that hide Android's Private DNS setting. Choose Cloudflare, Google, Quad9 or AdGuard, or enter your own DNS-over-HTTPS address or DNS-over-TLS host name (personal NextDNS and AdGuard servers keep your own filtering). Test DNS server checks the choice, and an option blocks connections instead of using the device's DNS while the server can't be reached. It is off by default: StreamVault keeps using your device's DNS, including its Private DNS setting. The setting is included in backups. Thanks @Utaku08 (#405).
- Combined sources (previously "Combined M3U") can now mix Xtream Codes accounts and Stalker portals with M3U playlists, so you can browse channels from several providers in Live TV without switching provider. The create and add dialogs show each provider's type. Each channel still plays, shows its guide and offers catch-up from its own provider. The Multiview channel picker now suggests favourites and recent channels from every provider in the active combined source. Background refreshes of Xtream and Stalker catalogs now cover every provider in the active combined source, not only the active provider, and "All channels" in a combined source opens faster with large providers. New combined sources list each provider's Live TV categories separately, each showing the category name with the provider's name under it; turn on "Merge Live TV categories with the same name" when creating one, or later in its new Options, to show matching categories as one. Existing combined sources keep merging categories as before, and the setting is included in backups. While a combined source is active, Search finds Live channels in all of its providers, with the provider's name shown when results come from more than one, and movie and series pages show "Also on" with the other providers that have the same title. A combined source can also cover Movies and Series: turn on "Include Movies" or "Include Series" in its Options (both start off). Movies or Series then list every provider's titles together, with each provider's categories listed separately under the category name with the provider's name below it, and each tile names its provider. Sorting, paging, previews and counts cover all providers; details, episodes, favourites and watch progress stay with the provider a title comes from. With a section left out, that section, and Search's results for it, come from the combined source's first provider. With Movies or Series included, Search finds titles in every provider of the combined source and leaves out categories you hid in its Movies or Series list. When duplicates are grouped (Settings, Movies & Series), the same title from several providers shows as one tile in the full Movies or Series list. It opens the copy you favourited, otherwise the first provider's copy, and the other providers' copies are listed under "Also on" on its page. Grouping across providers is prepared in the background the first time you open the section, so until it is ready each provider's copy shows separately.
- Movies and episodes keep the last 30 seconds you watched in memory, so skipping back plays straight away instead of downloading that part again (20 seconds with the Medium buffer, 10 seconds on low-memory devices). Live TV is unchanged: use timeshift to go back there. Thanks @Gokiy3456 for the suggestion (#319).
- The on-screen clock can now show during movies and series too. Settings > Live TV > Clock has separate "Show Clock on Movies" and "Show Clock on Series" switches next to the Live TV one, so you can have it on for any mix of the three. Position, size and font are shared, and both switches are off by default and included in backups.
- Single stream: watch a stream from its link without adding a provider. Choose Single stream next to Add Provider in Settings > Providers, or in the Live TV source switcher, paste a link (HLS, DASH, MP4, MPEG-TS, RTSP, RTMP, UDP or RTP), and press Play. Advanced lets you set a User-Agent and Referer, which are sent only to the stream's own server. Your last ten links are kept under Recent. On Android TV, Send from phone shows a QR code: scan it and type the link on your phone. A stream playing this way has no guide, recording, catch-up or channel switching, and is not added to watch history.
- Hand-made playlists: in the Single stream dialog or from the player's Add to playlist button, save a stream to a playlist of your own, new or existing. Playlists appear in Live TV, the source switcher and provider settings like other providers, labelled Playlist, and can join combined sources. Open one from provider settings to rename it, add, edit, reorder or remove streams, or delete it. If the link you add looks like a provider's whole channel list, StreamVault offers to add it as a provider instead. Hand-made playlists, and M3U files you imported from the device, are now included in backups with their content, so they restore on another device.
- Stream links opened from other apps (video, HLS and DASH links, and RTSP, RTMP, UDP or RTP addresses) open the Single stream dialog with the link filled in. Nothing plays until you press Play.
- Single stream and hand-made playlists support DRM. Under Advanced, choose ClearKey, Widevine or PlayReady and enter the license server URL, or for ClearKey the keys as `KID:KEY` (hex or base64; separate several pairs with commas). Leave the license empty to use the one named in the stream. Links pasted in the common IPTV form `link|User-Agent=...&drmScheme=clearkey&drmLicense=KID:KEY` fill these fields for you. Saved streams keep their DRM, stored as standard `#KODIPROP` lines.
- Single stream and hand-made playlists can send a Cookie, an Origin and any other request headers. Advanced has Cookie and Origin fields, and an Other headers field written as `Name=value&Name=value`. Headers in a pasted `link|Name=value` link fill these fields instead of being dropped. Like User-Agent and Referer, they are sent only to the stream's own server. Saved streams keep them as a `#EXTHTTP` line.
- M3U playlists: `drmScheme` and `drmLicense` on a stream line (`link|drmScheme=clearkey&drmLicense=KID:KEY`, or a license server URL) now set the channel's DRM. Before, they were sent to the stream's server as request headers, keys included, and the channel could not be decrypted.
- Sync watch progress (Beta): stop a movie or episode on one device and pick it up on another device signed in to the same Google account. Once you are signed in under Settings > Backup & Restore > Google Drive, StreamVault keeps Continue Watching, resume points and watched marks in step through a private file in your Google Drive. It uploads when you leave the player or the app and every few minutes while you watch, and checks for progress from your other devices when the app opens. The most recent viewing of a title wins, and removing a title from Continue Watching, or clearing watch history, removes it on your other devices too. Both devices need the same provider (same server and username). An episode of a series you have not opened on the second device still arrives: that device fetches the series' episode list by itself. A device whose clock is set wrong no longer overrides newer progress from your other devices. Live TV is not synced. The "Sync watch progress" switch is on by default; turning it off on a device stops that device from sending and receiving. The Drive backup itself is unchanged and stays manual.
- The player’s stats panel now shows how many seconds of video are buffered and, on live channels, how far behind the live broadcast you are watching (#407).
- Phone: "Keep playing when the screen is off" in Settings > Playback > Player controls (off by default). When it is on, a channel or video that is playing keeps playing, audio included, after you turn the screen off or leave the app, instead of pausing. While it plays in the background an ongoing "Playing in the background" notification appears with a Stop button, and it goes away when you come back to the app, press Stop, leave the player, or the playback stays stopped for about 20 seconds (for example after a sleep timer or a pause from your headset). Picture-in-picture still works as before. The setting is included in backups.

### Changed
- Combined sources in Settings > Providers now say what they do. "Use for Live TV" is now "Use this source", because it also decides what Movies and Series show. Each combined source lists the providers behind Live TV, Movies and Series, the one in use is marked, and turning it on says "Now using" and its name. Deleting one asks first. Creating one needs at least two providers, starts with Movies and Series included, and starts using it straight away.
- Provider cards and tabs in Settings > Providers now show "In combined source" when a provider is part of the combined source you are watching, and the button to switch to a provider is named "Use this provider", or "Use only this provider" when it is already in the combined source.
- Live TV shows the name of the provider or combined source you are watching under the Categories title (above the category chips on a phone) when you have more than one. With "Merge Live TV categories with the same name" on, each category now shows the providers it comes from.
- For Xtream Codes and Stalker providers, the EPG sync mode "Skip" and the guide source "Disabled" are replaced by the TV guide switch. Providers set to Skip keep their guide behaviour after the update: with Auto or External only they now use External only, and with Provider only or Disabled the guide is turned off. M3U playlists keep both options.
- Advanced options in provider setup no longer open on almost every edit, the MAG type field only shows for the Auto or Custom device model (a named model already sends its own), and the Stalker protocol picker is gone (Auto was always used in practice).
- On phones and tablets, StreamVault asks for notification permission the first time you start a download, instead of only when you record or set a reminder. The download starts whichever you choose.
- On a phone, options that only apply to a TV remote are hidden: coloured remote button shortcuts, refresh-rate matching, adding a provider by scanning a QR code with a phone, and the close-app button.
- The "Reverse channel switching direction" setting is replaced by the Live TV remote settings. If it was on, Up and Down and CH+ and CH− stay reversed after the update (#373).
- Holding the guide key (Right, or Left in right-to-left languages) now goes back to the last channel by default. A short press still opens the guide, on release; set the Right arrow's hold to "No action" for the old instant open (#373).
- After a channel change, the channel info banner no longer takes the remote: the arrows keep switching channels or opening panels while it shows, and OK opens the full channel info (#373).
- The channel list and the guide open on the side of the key that opens them, and pressing that key again in the channel list opens the categories. In right-to-left languages the categories now open from the arrow that points at the list (#373).
- New look for dialogs, buttons, chips, search and text fields across the app, with a clearer focus highlight and checked contrast in all nine themes. Dialogs fade in over one shared backdrop, and times use your language's digits (for example Persian or Arabic numerals). The close-app button is no longer in the top bar or the Settings header. Thanks @DefiniteCoding (#388).
- New top bar across the app, and a StreamVault logo while the app starts. To leave the app, press Back on Home and then press Back again within two seconds. Thanks @DefiniteCoding (#390).
- New Home screen: a large banner for the title you were watching or a recent movie or series, with Resume or Play, above a redesigned Continue Watching row that shows the minutes left. Category rows, saved category shortcuts and the create, rename and delete group dialogs have the new look. Thanks @DefiniteCoding (#393).
- New look for the Movies and Series pages and the movie and series detail pages: a large banner at the top, season tabs with the episodes in a row you scroll sideways, and soft fading edges while scrolling. On Android TV the detail pages no longer show an on-screen Back button (use the remote's Back) or the Copy link and Cast buttons, and episode cards on every device offer Play and Download only. Thanks @DefiniteCoding (#397).
- New Search screen: results in a two-pane layout with All, Live TV, Movies and Series tabs that show how many results each has (shown as "120+" when there are more). Results can be sorted and filtered with new Sort and Filters panels. Thanks @DefiniteCoding (#399).
- New look for Live TV, the Guide, Sports and Multiview, and for their dialogs and channel and category order editors. On Live TV, Quick filters is a button in the Categories header and opens a panel that also holds the hidden categories and hidden channels buttons. Thanks @DefiniteCoding (#402).
- New look for the live and VOD player overlays, side sheets, Up Next and the resume prompt. Up Next now also appears in the last 10 seconds of an episode that has no end-credits chapter, so the countdown ends as the episode does; Left, Right and OK move between Play Now and Cancel. Thanks @DefiniteCoding (#403).
- New look for Settings, provider setup, the Stremio screens, Downloads and Plugins. Choice dialogs open on the option that is already selected, the provider tabs in Settings open on the selected provider, and coming back to Settings puts focus on the selected category again. Small grey detail text in Settings and provider setup is easier to read. Thanks @DefiniteCoding (#404).
- Large movie and series libraries (up to 256 MB, such as providers with 200,000+ movies) now download in one request instead of falling back to loading every category one by one, so syncing large providers finishes much sooner.
- The provider TV guide now downloads as soon as live channels are saved, instead of waiting for movies and series to finish loading.
- "Check connection" no longer reports a provider as Unavailable just because it answered slowly while a sync was running. During a sync it waits longer and shows Unknown if the provider still doesn't answer.
- When a TV guide sync fails or only partly completes, the provider's details in Settings now show the reason (for example a timeout or a dropped connection). This now covers Stalker portal guides too.
- Cast buttons are now hidden on devices that cannot cast (no Google Play services or no Cast support, which includes many Android TV devices). Before, pressing Cast there only showed an error.
- The Medium and Large live buffer sizes now really keep more video on HLS live channels. Medium plays about 15 seconds behind the broadcast and Large about 30 seconds, so a network drop up to that long no longer stops the picture. Before, both stayed about 10 seconds behind and the bigger buffer could never fill. When a provider’s playlist is shorter, playback goes as far back as the playlist allows. Auto is unchanged, and channels sent as a plain MPEG-TS stream (.ts) are not affected (#407).
- The Small live buffer size is gone. It played exactly like Auto; if you had chosen Small, Auto is now selected, including when you restore an older backup (#407).
- Auto live buffer: StreamVault no longer trusts a channel’s name to decide that it is 4K. It measures what the channel really sends, and a channel that plays in true 4K or at a very high bitrate (12 Mbps or more) gets the large live buffer, about 30 seconds behind the broadcast, the next time you open it (about 15 seconds on devices with little memory). Channels only named “4K” or “UHD” keep the normal buffer, and a channel that later drops to a lower quality goes back to normal (#407).

### Fixed
- DRM channels whose license server checks who is asking: the license request now carries the channel's User-Agent, Referer and Origin, as its video requests already did. Cookies and other headers are not copied, and license headers set in the playlist take priority. This also applies to single streams with DRM.
- M3U playlists that repeat the `#EXTM3U` line, as joined playlists do, no longer lose their TV guide links when a later line has none. The guide links of every line are used, up to eight.
- Pop-ups are now only as tall as what is in them. Short questions such as "Discard setup draft?" used to fill most of the screen.
- Fixed Live TV staying on one provider while Settings showed another as in use. Editing a provider, or a sync finishing in the background, could change the active provider without Live TV, and a manual sync could switch Live TV away from a combined source. Existing mismatches are repaired when the app starts.
- Providers added without a name are now named after their server (for example "tv.example.com") instead of "login@server:port" or "get.php". Existing automatic names are replaced at the next start; names you chose stay as they are.
- A custom channel order in a combined source with separate categories is no longer lost after a sync or after renaming a provider.
- In a combined source, Movies and Series headings start with the category ("Action · Provider"), so a long provider name no longer hides it. Live TV channel rows show the provider beside the schedule, and long provider names are shortened instead of squeezing channel names, buttons and titles.
- The Movies and Series pages no longer say their titles are from "the current provider" when a combined source shows titles from several.
- Renaming a combined source, or adding, removing or switching its providers, now updates Live TV right away.
- Fixed exporting a backup failing with "Cannot export provider-scoped settings: Home default category id … was not found unambiguously during export" when a custom favorites group was set as the Live TV default category. The group is now saved in the backup and is the default category again after a restore, including on another device. Other leftover settings no longer stop an export either: a default, hidden or pinned category, a hidden channel, a group shown on Home or a deleted provider's settings are left out of the backup when what they point at no longer exists. Restoring with existing items kept now also finds a group chosen as the default category, the Guide category or shown on Home when your device already has a group with the same name.
- Fixed casting from a phone to a TV playing the video with no sound and no subtitles. StreamVault now tells the TV what kind of HLS segments the stream uses, so the TV plays the audio too, and after the TV loads the stream it switches to the audio language and subtitle you had on the phone (or turns subtitles off if you had none). Subtitles now reach the TV too: the phone reads the subtitle you are watching with (downloaded from OpenSubtitles, picked from the device, from an add-on, or the provider's own files), converts SRT, ASS, WebVTT or TTML to a format the TV can show, and hands it to the TV over your home network while you cast. Keep the phone on the same Wi-Fi as the TV. If the stream's audio is in a format most Chromecast devices cannot play (such as MP2, DTS or Dolby Digital) and the phone does not convert it (see "Cast audio conversion" above), the "Casting" message warns that the TV may have no sound.
- Fixed live channels reporting "Video playback stalled on this device" after the network dropped for a while. A network outage leaves nothing to decode, yet the player counted it as a frozen decoder: after a second outage within about 90 seconds it gave up on the channel or switched to another stream, although the channel would have resumed by itself when the network came back. Repeated outages could also mark the device's hardware video decoder as faulty, so later channels started on the slower software decoder. The player now waits for the network instead, and only a picture that stays frozen while video is buffered counts as a stall (#407).
- Fixed channels showing "--" where the number should be when Live TV channel numbering is set to Hidden. Hidden now shows no number at all on Live TV, the Guide, Home, Search and the player's channel lists, which also no longer show 1, 2, 3 in its place (#409).
- Fixed the Guide, and channel up and down in the player, sorting channels by name when Live TV channel numbering is set to Hidden. They keep the provider's channel order again (#410).
- Fixed Continue Watching on Home and Series bringing back an older episode, such as one you had stopped half-way, after you watched the next episodes to the end. A series now follows the last episode you watched, and leaves the shelf when you finished it. An episode that autoplay moved on from during the credits also stays watched (#411).
- Opening the app while a provider refresh was running in the background (for example right after turning the TV on) could show no provider at all: Home was empty, Settings > Providers said no providers were configured, and the first-run screen stayed on "Preparing your library" until the refresh ended, which on a large provider could take minutes. Screens now load straight away during a refresh (#406).
- Refreshes no longer hold the database for long stretches. Channels, movies and series are applied in short steps instead of one long one, and the search index is no longer rebuilt from scratch on every refresh. This also lets favourites, watch progress and other changes you make during a refresh save straight away (#406).
- Refreshes that replaced a channel could drop it from its extra categories (for M3U channels listed in several groups) and leave stale entries in search. Both are fixed; a one-time search index cleanup runs in the background after the update (#406).
- Settings > Providers shows "Loading your providers…" while the list loads instead of "No providers configured", Home shows a loading indicator instead of an empty screen, and if the library takes longer than 10 seconds to open, the first-run screen says it is being refreshed (#406).
- Fixed the app staying sideways on a foldable phone after playback. If you turned the player to landscape (with the rotate button or "Rotate to landscape when playback starts"), unfolded the phone and then left the player, Home and every other screen stayed in landscape once you folded it again, until the app was restarted. Leaving the player now always gives the screen back its normal rotation.
- Fixed unreadable text in a provider's advanced settings. The chosen option under "Xtream Live Sync", "Stalker auth mode" and "EPG Sync" showed its name in black on a dark background in most themes. It now uses the theme's text color, like the Guide source and Channel logo options.
- Restoring a backup made before 1.2.9 now keeps settings for M3U groups whose title lists several groups (for example `Sports;HD`). Hidden and pinned categories, a default category, a locked (PIN-protected) category and a combined source's category order saved under that name now apply to the first group (`Sports`), where the channel is now listed. Before, they were reported as not restored.
- Fixed backups leaving out two settings: the text size chosen in Settings > App & Remote > Appearance & language, and the sports and leagues you turned off in the Sports hub. Both are now saved in backups and come back on restore, including from Google Drive. A backup made earlier simply doesn't change them.
- Fixed restoring a backup with Settings included failing since Secure DNS was added to backups. The Secure DNS settings were saved in the backup, but the restore then stopped before applying any setting, so Settings and Split-screen presets came back as failed. Both restore again, and a backup made by 1.2.9 earlier restores the same way after updating (#405).
- Fixed backups losing a combined source's saved category order, pinned categories, per-category channel order and Guide default category when the source keeps each provider's categories separate (the default for new combined sources). They are now saved and restored under the "Provider › Category" names. If the source on the device uses the other category setting than the backup, its current order is kept and a restore notice is shown.
- Fixed watching a series episode making the provider's panel show the previous and next episodes as playing too, which used up extra connections and could get accounts flagged or suspended. The player no longer opens the neighbouring episodes in the background when they are single video files (MP4, MKV and similar). For HLS or DASH episodes, it opens them only when your account allows at least three connections (#400).
- Stalker portals that refused the login with "Old firmware, missing metrics or hash" or "Your device is not supported", while other apps connected, now connect. When a portal asks for the full MAG device identity, StreamVault now retries once with a serial number, device IDs and device hash derived from your MAC address, the way other MAG apps do, and keeps them for that provider. It also sends them as the second login step, which portals that check a MAG device's hardware hash accept from non-MAG apps. Values you entered yourself are never replaced. The app also reports a current MAG250 firmware version instead of a very old one.
- Fixed Live TV sometimes opening with the remote's focus in the wrong place. With a default category set, Live TV now always opens on that category's first channel (it often stayed on the category list); without one, it always opens on the selected category.
- Fixed Downloads on a TV usually leaving the remote's focus on the Downloads tab in the top menu. It now opens on the Change download folder button.
- Fixed a live channel that stopped for good showing a short message and then a frozen picture. The player now keeps an error panel with Retry on screen.
- Fixed M3U channels offering "Try another path", or switching to it on their own when a channel failed to start, and then failing with "Malformed URL". That fallback is only used for Xtream channels now.
- Fixed DRM-protected M3U channels failing with an unsupported-format error when the stream link has no file extension (for example `https://host/mpd/123` with a ClearKey or Widevine license but no `manifest_type`). They now open as DASH.
- Fixed M3U channels marked as Smooth Streaming (`inputstream.adaptive.manifest_type=ism`) losing that setting after the playlist was saved, so they were opened as the wrong stream type.
- Adding a Jellyfin server while a combined source is active no longer asks to add it to that combined source, which always failed. Combined-source errors in Settings are now shown in your language instead of English.
- Provider types on checked rows in the combined-source dialogs are now readable in every theme.
- Fixed the Live TV source switcher (Settings > Live TV > Channel list & guide > Show Live Source Browser) listing only M3U playlists and showing "No Provider" for Xtream, Stalker and Jellyfin. It now lists every saved provider and combined source, with its type, and picking one makes it the active provider. The list opens below the switcher at the full width of the Categories panel instead of squeezing names one letter per line, and Quick filters is hidden while it is open. On a phone, the Live TV sources sheet also shows each source's type, in your language.
- Fixed Back walking through every tab you had opened before reaching Home. Back from Live TV, Movies, Series or any other main screen now goes straight to Home.
- Fixed Live TV opening on an empty Favorites list when you have no favourite channels. It now opens on All Channels.
- Fixed the player's Resume button reading "CV" or "Curriculum" in German, Spanish, French, Hebrew and Portuguese. Thanks @DefiniteCoding (#403).
- Fixed subtitle files from Jellyfin not showing when the provider picks the stream at playback time. Thanks @DefiniteCoding (#403).
- Fixed links that open Settings with more than one option at once (for example a backup file together with the Trakt page) losing every option after the first. Thanks @DefiniteCoding (#390).
- Fixed the full TV guide never downloading after you browsed the guide or watched channels on Xtream and Stalker providers. Programmes fetched on demand for the channels on screen marked the guide as freshly synced, so only a few hundred programmes showed up instead of the provider's full guide.
- Fixed guide downloads that failed with a provider server error (HTTP 5xx) or a dropped connection not being retried during the sync.
- Fixed a channel occasionally losing most of its guide right after a full guide download. If you opened the channel just as the download finished, the few programmes fetched for it on demand could replace its full guide until the next sync.
- Fixed ongoing Stremio series (for example from Cinemeta) opening as live streams with only "Find streams" and no season or episode list. They now show their seasons and episodes, continue to the next episode, and are included in new-episode notifications (#366).
- Fixed the "External player" playback setting doing nothing. Playback opens in your external player again, and if none is installed or it fails to start, the app tells you and plays the stream itself. The "Ask every time" option now has its own label and shows the Android app chooser. The player controls offer "Open in external player" again for http(s) streams (#360).
- Fixed some HLS live channels playing with no sound, most often channels with MP2 audio. Their playlists list only the video format, so the player never noticed the audio; it now checks the stream itself for these channels. Channels whose playlists list their audio still start as fast as before. Thanks @kesff for finding the cause (#384).
- Fixed HLS recordings failing with HTTP 403 or 404 on providers that redirect the stream to another server, while normal playback worked. Recordings now follow the redirect like the player does (#299, #300). A 401 response during recording is now logged with the same diagnostics as a 403.
- Fixed movies and series from hidden categories appearing in the Top Rated, Recommended and Related rows on Home, Movies and Series (#346).
- Fixed the Movies and Series title and category counts staying at their old values while a sync added titles. They now update as the sync runs (#358).
- Fixed the "Saved" count on Movies and Series stopping at 18. It now shows the real number of saved titles (#361).
- Fixed the series Resume button pointing at an episode you had already finished when the provider didn't send episode lengths. It now uses your watch history and moves on to the next episode (#361).
- Fixed the audio, subtitle and other side panels in VOD playback being impossible to close by touch on phones. Tap outside the panel or use its new close button (#375).
- Fixed the Live TV category list. One press of the key that opens the channel list sometimes opened the category list right after it, the arrow pointing away from the category list (Right by default) opened the guide on top of it, and the category list never closed by itself. That arrow now opens the focused category's channels like OK, and the category list closes after the same idle time as the channel list (#385).
- Fixed external guide downloads that failed with "stream was reset: CANCEL" never being retried. The app now retries them, falls back to an HTTP/1.1 connection when the server keeps resetting the download, and shows a readable error instead of the raw network message (#23).
- Fixed M3U playlist errors always showing "Playlist download failed." The provider now shows the actual reason, such as wrong credentials (HTTP 401/403), playlist not found (HTTP 404), a proxy login error (HTTP 407) or an unsupported link type (#244).
- Fixed long-press paste not working in the provider setup fields on phones and tablets (#246).
- Fixed M3U channels and movies keeping their old stream links after the provider changed the password or token inside the links, which made the whole playlist fail to play until the provider was deleted and added again. The links now update on the next sync.
- Fixed different streams in the same M3U playlist being merged into one and the rest dropped when their links only differed by a long ID, such as AceStream links or links ending in a file hash or UUID.
- Fixed Arabic, Hebrew, Cyrillic, Chinese, Japanese and Korean channel names all being treated as the same channel, which grouped unrelated channels together. Names such as "CBS - News" and "NBC - News" are no longer grouped together either, and a number like the one in "TV 360" is no longer mistaken for a resolution. Channels regroup correctly on the next sync.
- Fixed editing a provider's server address or username resetting your manual channel order, favorites order and custom group order.
- Fixed restoring a backup skipping favorites and history for providers whose address contains a query (for example `get.php?username=...`) or that use a local playlist file.
- Fixed a "Replace" restore with Saved Library selected but Preferences not selected deleting all your hidden categories.
- Fixed favorites and history from old-format backups (before backup format 14) being attached to unrelated channels on a new device or after reinstalling. Items that can't be matched safely are now left out instead.
- Fixed Stalker portals playing the previous episode, or the previously opened catch-up programme, when you started another one on the same series or channel within a minute.
- Fixed Xtream movie details failing to load on panels that send empty movie information (`"info": []`).
- Fixed a crash when opening a series that lists two episodes with the same number in a season (for example two language versions or Part 1 and Part 2). Both episodes now show and play.
- Fixed a crash on Android 7–10 when you have more than about 1,000 favorite or hidden channels, or very large custom groups.
- Fixed the app crashing when a recording or download failed and the follow-up step also failed, for example when storage filled up during a recording. After a crash caused by full storage, the interrupted recording no longer restarts into the full disk and crashes the app again; it is marked as failed for lack of space instead.
- Fixed the audio/video sync setting doing nothing until you restarted playback. Turning it on or off now takes effect on the stream that is playing.
- Fixed live channels jumping back to the live edge and reconnecting after a short audio glitch, for example when the TV switches HDMI or audio output. The player now restarts only if the audio really stopped.
- Fixed streams that keep failing right after they start retrying fast forever ("retrying 1/1"). After a recovered error, the retry counter only resets once playback has stayed stable for 30 seconds (#278).
- Fixed the TV screen going black twice when you change channel or the player restarts with "Match frame rate" on. The display refresh rate is kept while the next stream starts instead of being reset and set again.
- Fixed pressing Home while a stream was still loading or buffering letting it start playing in the background.
- Fixed Channel Up and Channel Down in the Recent category switching back and forth between the last two channels. They now step through the Recent list in the order it had when you started zapping.
- Fixed next episode, previous episode and autoplay picking the wrong episode or repeating the same one when a series has duplicate or missing episode numbers (#361).
- Fixed pressing Back or Home while the next movie or episode was loading saving the old title's position under the new one.
- Fixed the provider status showing the guide download's error or partial result after a successful channel sync, and a successful channel sync being reported as failed, when the channel and guide syncs ran at the same time.
- Fixed a failed background refresh switching off your selected provider even though its channels were still there. The provider now only shows an error, and edits you make during a long sync (for example renaming it) are no longer overwritten when the sync finishes.
- Fixed background channel and guide updates for large playlists being stopped by Android after about 10 minutes and starting over every time. Updates that take longer than a few seconds now run with an "Updating channels and playlists" notification so they can finish.
- Fixed scheduled recordings being silently lost when Android would not let the recording service start (for example after many hours of recording in one day). The recording is now marked as failed with a notification, and the next episode of a repeating recording is still scheduled.
- Fixed recordings and reminders not being scheduled at all on Android 14 and later when the app is not allowed to set exact alarms, which is the default on new installs. They are now scheduled anyway and may start a few minutes late. After scheduling a recording in the player, an "Allow exact timing" button opens the system setting.
- Fixed importing a backup file being able to remove or replace the parental PIN and lower the protection level without knowing the current PIN. Importing settings on a device that has a PIN now asks for that PIN first. Without it, a backup can only keep or raise the protection.
- Fixed the wrong-PIN lockout being cleared by changing the device's date and time. The 15-minute lockout now runs on a clock the user can't change until the device restarts.
- Fixed unlocking a Stremio-compatible catalog or genre unlocking only one of its parental categories, so the content stayed locked after entering the correct PIN.
- Fixed categories unlocked with the PIN staying unlocked after the protection level or a group's protection settings changed. Unlocked categories now also lock again when you leave the app (Home, another app or the screensaver).
- Fixed Stremio-compatible catalog rows and item pages showing and playing titles whose own name or genre is locked or hidden by parental controls. Locked titles now ask for the PIN before showing streams, and hidden or locked titles are removed from catalog rows.
- Fixed the PIN dialog being hard to read in the Light theme and not responding to the remote's number keys. Number keys and the remote's delete key now work, the focused key is clearly marked, and the dots show filled and empty positions by shape as well as colour.
- Fixed favourite channels from adult or locked groups showing on the Home screen when parental controls are set to hide them.
- Fixed a locked category in a combined-playlist guide staying locked after entering the PIN.
- Fixed channel search becoming very slow on large playlists when the quick search finds nothing (for example a typo, or part of a word). The fallback search no longer re-sorts the whole channel list for every page it reads. Movie and series search use the same faster fallback.
- Fixed the guide and channel lists stuttering while a large TV guide is downloading. Guide data is now saved in fewer, larger steps, and the open guide updates at most a few times a second while it loads.
- Fixed a search in the TV guide loading every page of the channel list in the background and re-running the search for each page, which kept the CPU busy on large playlists (#76). Filters such as "Scheduled only" now stop loading more pages after a few pages with no matches.
- Fixed opening the guide on a channel far down a large list loading the guide 60 channels at a time until it reached that channel. The guide now jumps straight to the channel and loads programmes for the rows you scroll to. If the channel is not in the selected category, focus goes to the first row right away.
- Fixed large movie and series downloads that lose their connection partway through being reported as "Malformed JSON" and not retried (#334). They are now treated as network errors and retried, and cancelling a sync no longer records a failure.
- Fixed M3U playlists losing a channel's user agent, referrer, DRM settings or group when the `#EXTVLCOPT`, `#KODIPROP` or `#EXTGRP` line comes before `#EXTINF` instead of after it (#71, #144).
- Fixed M3U channels with an empty `tvg-id=""` not matching the TV guide by their `tvg-name`, and empty `group-title=""` creating a nameless group (#351).
- Fixed M3U channels without a duration in `#EXTINF` (for example `#EXTINF:tvg-id="x",Name`) losing their first attribute, usually the guide ID (#351).
- Fixed one very long line in an M3U playlist (for example a huge embedded logo) making the whole import fail. Only that entry is skipped now, and an over-long logo or other optional field is dropped while the channel is kept (#244).
- Fixed M3U playlists that use relative stream links (for example `live/channel1.m3u8`) importing those channels as invalid. The links now resolve against the playlist's address (#244).
- Fixed very large M3U playlists (over 100 MB uncompressed) failing to import. The limit is now 512 MB (#244).
- Fixed Xtream library indexing getting stuck forever behind one category that the provider always fails to return. The category is skipped after three failed attempts and indexing continues (#334).
- Fixed Xtream library indexing skipping or repeating categories when the provider's category list changed between sync runs (#334).
- Fixed TV guides whose channel IDs differ from the playlist only in letter case or surrounding spaces (for example `bbc1.uk` vs `BBC1.UK `) showing no programmes (#351).
- Fixed XMLTV channels with several display names using only the first, often a channel number, for guide matching. Up to eight names are kept now and a real name is preferred over a number (#351).
- Fixed Stalker portals logging in again over and over when a session expired during a sync, which could trip the portal's rate limit. Requests that fail on an old session now reuse the new one instead of discarding it (#105).
- Fixed a Stalker category failing to load completely when the portal ignored the page number or added items while the category was loading. The app now keeps what it loaded and continues with the new page count (#105).
- Fixed Stalker portals with more than about 5,000 live channels always loading the channel list page by page. The whole list now downloads in one request (#105).
- Fixed Xtream providers whose server address was saved with `player_api.php`, `get.php` or `xmltv.php`, or with `?…` or `#…` at the end, failing to log in and play. The address is now cleaned up, also for providers already added (#344).
- Fixed a `+` in the password of a pasted `get.php` link being turned into a space, which made the login fail (#246, #344).
- Fixed pasting a `get.php` link from a server installed under a sub-path (for example `http://host/panel/get.php?...`) dropping `/panel` from the server address (#344).
- Fixed MAC addresses typed with Arabic or Persian digits being rejected, provider names being cut in the middle of an emoji, and links with spaces in the path being rejected in provider setup (#246).
- Fixed playback stuttering or the app running out of memory on low-memory TVs when the in-memory pause-live-TV buffer was used. The player buffer and the pause-live-TV buffer now share one memory budget (#319).
- Fixed a paused stream starting to play by itself when the player switched to the software decoder after a decoder error, and a live channel jumping to an old position when that happened (#316).
- Fixed some network errors being reported as "format not supported" and not retried because their message contained the word "unsupported" (#316).
- Fixed encrypted streams with missing DRM keys showing "No compatible audio decoder". The player now says the DRM keys are missing (#316).
- Fixed streams whose video can't be played on the device (unsupported video codec or missing DRM keys) playing only the sound over a black screen with no message. The player now shows an error (#71).
- Fixed choosing TextureView in the player settings being silently switched to SurfaceView. Your choice is now kept; only the automatic mode can switch (#22).
- Fixed the player re-reading the device compatibility history from the database on every channel change (#22).
- Fixed a channel that needed the software decoder keeping every channel you switched to afterwards on the slower software decoder. The next channel uses your decoder setting again (#316).
- Fixed movies and episodes whose length the provider doesn't report never being marked as watched when they finish (#361).
- Fixed Play/Pause, Rewind and Fast-forward not working while the "next episode" countdown is showing. Pausing or rewinding now also cancels the countdown (#228).
- Fixed subtitle search giving up when the first search (by movie ID) failed instead of trying the search by title (#275).
- Fixed recordings that started after the programme had already ended, or that saved no data, showing as completed in the recordings list and failing to play. They are now marked as failed and the empty file is removed (#300).
- Fixed the app closing, and stopping any running recording or download, when the system Live Channels app tuned to a broken or unusual channel link. Live Channels now shows the video as unavailable instead (#13).
- Fixed Live Channels not playing HLS channels whose link has a query string, such as `index.m3u8?token=...`.
- Fixed "Continue watching" items on the TV home screen from a provider you are not using opening the app's Home screen without explanation. The app now says the item belongs to another provider, and the home screen list is refreshed when you switch provider (#324).
- Fixed channels and groups you hide or lock still showing in the system Live Channels app until the next sync. Live Channels now updates shortly after you hide or lock something, including a single channel (#13).
- Live Channels now shows programmes from your external TV guides, not only the provider's guide, shows channel logos, lets you pick audio and subtitle tracks, and supports pausing and rewinding live TV on HLS channels (#351).
- Fixed M3U playlists sometimes missing from the live source switcher right after the app starts (#368).
- Fixed adding a provider, or syncing a provider you are not using, switching the active provider without switching Live TV to it. A new provider now becomes active only when it is your first one (#368).
- Fixed the first channel or video opened right after the app starts (for example from a launcher shortcut) being saved to history while incognito mode is on (#324, #377).
- Programme details in the guide now show the programme's image and its full description, which you can scroll with the remote (#274).
- Fixed the guide's category picker showing match and channel counts in English in every language (#76).
- Fixed the "System" time format ignoring the device's 24-hour setting. Times now follow the device setting in the guide, the player clock, Settings and the movie and series screens (#298).
- Fixed leaving the provider setup screen cancelling a provider that was being added from a phone. The add now finishes, and an error shows when you come back to the screen (#314).
- Fixed the phone pairing QR code pointing to the VPN address when a VPN is on, so a phone on the home network could not connect (#314).
- Error, progress and warning messages from provider setup, sync, backup import and provider deletion are now shown in your language instead of English, including portal errors such as Stalker HTTP 512, Jellyfin sign-in errors and the "Favorites" category name (#292).
- Fixed series without a TMDb id hiding the Trakt watchlist, rating and list buttons. The app now looks the show up on Trakt by title and year, and if it still cannot find it, shows the buttons disabled with the reason (#381).
- Movies and Series no longer re-read their category counts several times for every batch during a sync. Counts still update while the sync runs (#358).
- Fixed typing quickly in provider setup text fields dropping characters, and the remote's up and down keys not leaving a text field.
- The provider setup, guide, programme details and series details screens now have one highlighted main button, a clearer focus outline, and a check mark on the selected option instead of colour alone. The "Show QR code" button in provider setup is visible again in every theme.
- Fixed search not finding titles with hyphens, apostrophes, slashes or dots, such as "Spider-Man", "9-1-1", "L'Équipe", "AC/DC" or "S.W.A.T.". Search also finds a word in the middle of a Chinese, Japanese or Korean title, and a one-letter word in a longer search such as "Vitamin C".
- Fixed downloads also being copied into the app's internal cache, which could fill a TV box's storage with a second copy of every download.
- Fixed the guide search box dropping letters typed while a search was running.
- Fixed guide search finding nothing on All Channels and merged categories when using a Combined M3U source.
- Fixed two backup restores running at the same time, or a backup that lists the same provider twice, creating duplicate providers.
- Fixed Stremio account sync reinstalling add-ons you removed, and losing your add-on order. Only add-ons newly added to your Stremio account are installed.
- Fixed guide programme search finding nothing for programmes from an external TV guide, including the guide link in an M3U playlist. Only channel names matched before.
- Fixed guide programmes with no end time being dropped. They now end when the next programme on that channel starts.
- Fixed a guide with an unknown time zone failing to import. The guide now imports using its own time offsets.
- Very large external guides no longer fail to import when they reach the programme limit. The programmes read so far are kept, and the source shows a warning.
- Fixed Stalker guides showing programmes from other channels, programmes dated 1970, and wrong programme lengths.
- Fixed Stalker movies and episodes sometimes getting a wrong file type, such as "php", which could stop them from playing.
- Fixed a long sync of a large provider sometimes starting a second sync of the same provider halfway through.
- M3U playlists with movie classification turned on sync faster.
- Fixed a Jellyfin library that came back empty while the server was rescanning wiping your Jellyfin movies and series. Retrying a single Jellyfin section after a failed sync also works again.
- Fixed two TVs signed in to the same Jellyfin account signing each other out.
- Fixed disconnecting a Stremio account stopping Stremio sync for good until the app was restarted.
- Large playlist, catalog and guide downloads are no longer copied into the app's cache, which saves storage on TV boxes.
- Opening Xtream movie and series details is faster, because the categories are no longer downloaded again each time.
- The guide, channel lists and search no longer reload every time an unrelated setting is saved, which made screens flicker or stall during a sync.
- Deleting a large provider no longer freezes the app while it runs. The progress bar now moves steadily, and the space is given back afterwards.
- Refreshing a large external TV guide no longer blocks saving watch progress and favorites while the new guide is switched in.
- Fixed watch progress no longer being saved for anything after a provider was deleted while its content was playing.
- Removed TV guides that a playlist no longer uses, and data left behind by an interrupted guide refresh, which could take up a lot of storage.
- Deleting old guide programmes during daily maintenance no longer blocks the app for long periods.
- Fixed cleanup after deleting a provider getting stuck on one item and never finishing, which could leave recording alarms for content that no longer exists.
- Fixed search results showing the same movie or series twice, or skipping some, when many titles have the same name. The same applies to channels with the same number.
- Fixed search results showing a filled heart for items that are only in a custom group, not in Favorites.
- Channel lists open faster on providers with many channels, and the guide imports faster and uses less storage.
- Typing the first one or two letters in search is faster on devices with several large providers.
- Fixed moving an M3U item to a different type, or onto an existing episode, deleting that item's watch progress and favorites.
- Fixed some actions showing an error message when you left the screen before they finished.
- Fixed a live channel whose picture froze for good staying frozen. The player now reconnects once, and if that fails it shows the error with a retry button.
- The play and pause buttons on remotes, Bluetooth headsets, HDMI-CEC and Google Assistant now follow the same rules as the on-screen controls. They no longer start playback behind the "playback quality" notice, and pausing live TV from them keeps your place.
- Playback now pauses when headphones are unplugged or a Bluetooth headset disconnects, instead of switching to the speaker.
- Fixed playback starting by itself after a notification sound, while you had it paused or while the "playback quality" notice was showing. Opening a paused stream no longer stops music playing in another app.
- Forced subtitles, such as translations of foreign-language dialogue, now show when you have not chosen a subtitle language. Closed captions now show on live channels when captions are turned on in the system settings. Choosing "Off" still turns all subtitles off.
- Fixed paused live TV losing its rewind range, or recording into one ever-growing file, when the TV corrected its clock.
- Fixed a live channel stopping with a "not found" error after a short server hiccup. The player now retries a few times first. Cloudflare errors 520 to 524 are retried too.
- Fixed a rare problem where live channels stopped recovering from stalls for the rest of the session.
- Rewinding and returning from paused live TV now plays the recorded part as a local file, so it is no longer treated as a live stream by stall recovery.
- Fixed returning to the player during a catch-up replay (after opening Settings or MultiView) switching to live TV. The replay now continues where you left it.
- Your sleep and idle timers now keep running when you leave the player and come back, instead of being reset. A timer that runs out while you are away no longer closes the player when you return.
- Opening MultiView now fully stops the main player, so the tiles no longer fail with "max connections" or decoder errors on accounts and devices with tight limits.
- A channel that fails long after you switched to it, or with "Auto-Return on Bad Channel" turned off, now shows the error with Retry instead of jumping back to the previous channel.
- Holding CH+ or CH- now moves through the channel banner and tunes only the channel you stop on, instead of opening every channel on the way.
- Fixed a rare black screen when switching channels right after opening a channel full screen from the Home preview.
- CH+ and CH- now keep working after the playing channel is removed from the list (for example unfavorited), and the "channel not found" message shows only once.
- Fixed fast channel switching while casting sometimes leaving the TV on a different channel than the one shown on the phone.
- Movies and episodes watched on a Cast device now continue from where you stopped on the TV, and Continue Watching shows that position.
- Live channels in raw MPEG-TS format are no longer sent as they are to the Cast device, which cannot play them. Unless the phone converts the channel for the TV (see "Cast audio conversion" above), the app shows that the stream cannot be cast and keeps playing locally.
- Channels without guide data no longer ask the provider for the guide every 30 seconds while they play.
- MultiView now limits the number of tiles to what the device's video decoders can play at once.
- The Guide now follows the clock while it stays open: after a few hours it moves its time window on by itself, so the now-line and the "on now" highlight no longer disappear. Coming back to the Guide after watching for a long time opens it on the current time.
- "Now", the day jumps and the page jumps in the Guide now scroll back to the start of the new time window, so the current time is in view instead of the old scroll position.
- Moving the Guide by half an hour or a day no longer reloads the whole channel list and every channel you scrolled past. Only the rows around the screen are reloaded and the rest fill in as you scroll, so time jumps are much faster in large channel lists.
- Fixed invisible programme cells in the Guide that took D-pad focus (focus seemed to disappear when pressing Right). Overlapping, duplicate, zero-length and off-screen programmes are now cleaned up before the row is drawn.
- The Guide redraws less often: the clock updates once a minute, exactly on the minute, and only the parts that show the time are redrawn.
- Fixed a possible crash when the Guide opens on a channel further down the list on a small screen.
- The Live TV list's "now playing" now changes when a programme ends, and no longer shows a programme that already ended or has not started yet when the guide has a gap.
- The Live TV list no longer asks for guide data twice after every update or after adding a favorite.
- Live TV categories with a custom channel order no longer re-sort the whole category on every page, search keystroke and sync update.
- The Sports screen no longer keeps every channel list loaded and re-filtered in the background after you leave it, and channel updates during a sync no longer replace the events you were looking at with a loading spinner.
- "Play Catch-up" in the Guide now tells you when the programme is no longer available instead of doing nothing, and the channel preview keeps playing.
- Cancelling while a new provider is connecting or syncing no longer shows an error afterwards, and the half-added provider is removed instead of being left in Settings.
- Editing a playlist-file (M3U file) provider no longer deletes the old file before the new one is saved, so a rejected edit keeps a working playlist.
- Restoring a large backup uses much less memory, so it no longer crashes low-memory TVs, and an out-of-memory problem is reported as a normal error.
- Google Drive: when access is revoked or expires, the app now refreshes it once and, if that fails, shows the Drive sign-in option again instead of still saying "signed in". A Drive rate limit no longer signs you out.
- Leaving Settings during a backup import or export no longer stops it halfway with mixed old and new settings, and a cancelled or failed export to a USB or cloud folder no longer leaves a broken backup file behind.
- Items waiting to be restored after a sync (for example a favorite the provider removed) are now given up on after 10 tries or 14 days instead of being retried forever, and a Replace restore then goes ahead with what could be matched.
- A Replace restore of hidden channels, preferred stream versions, audio and subtitle choices or Multi-View presets no longer loses your existing values if writing the new ones fails.
- Restoring a backup made by a newer version no longer stops halfway on an unknown value; those entries are skipped.
- Retrying a backup import that ended partly finished no longer undoes settings you changed since the first try.
- Re-importing a backup after a partly finished restore now restores the providers again instead of reporting them as imported while skipping them.
- Provider passwords from a Google Drive backup are now restored even when the restore only partly finishes, and are matched by provider type and MAC address so the right account gets the right password.
- The Stremio directory and "Add from phone" no longer stay empty or do nothing when opened right after the app starts.
- Fixed a possible crash when a recording's stop time arrives while the app is in the background.
- Two overlapping recordings from the same M3U playlist are no longer refused because of the playlist's default connection limit.
- A scheduled recording that cannot start because the storage is missing or not writable now shows as failed and notifies you, instead of staying "upcoming" and retrying.
- Recordings now stop cleanly, keeping what was recorded, when free space runs low during recording, instead of failing when the disk is full.
- A recording interrupted by an app restart is no longer overwritten from the start; it continues in a new part.
- A recording that resumes after an interruption no longer shows a "Recording failed" notification, and the first part is kept as completed. Several failure notifications are now grouped together.
- Fixed a possible crash when a programme reminder fires while the database is busy; the reminder is retried instead.
- Tapping a programme reminder now opens that channel instead of only the app's home screen.
- Installing or updating any app no longer makes StreamVault wait on plugin checks, which could cause an "app not responding" error.
- Starting and stopping torrent playback no longer freezes the screen, and a slow first start can be retried.
- Downloads now pause when Android or you stop the download service (for example from the active apps list), instead of continuing in the background.
- Stalker portals that report unlimited connections (max_online 0) can now be added; setup no longer fails.
- Xtream channels with a negative channel number or catch-up length are no longer silently missing from the channel list.
- Leaving a screen or cancelling an operation while it is loading no longer shows a false error, and a cancelled Google Drive sign-in or sign-out no longer signs you out.
- Search now matches Arabic spelling variants (أحمد and احمد, ة and ه, with or without vowel marks), Russian ё and е, and Greek final sigma, and a single Chinese, Japanese or Korean character is now a valid search.
- On Android 7 to 10, syncing a movie or series category with more than about 1,000 titles, and several other large lookups, no longer fail with a database error.
- Search results now refresh by themselves when background indexing finishes, and a slow search keeps waiting instead of reporting a failure.
- The Home screen's Continue Watching and recommendation rows show a degraded state instead of crashing when the database is busy or full.
- Continue Watching uses a single database query, so the Home screen does less work while you watch.
- Guide (XMLTV) imports are faster on TV boxes, because the parser can now be compiled by Android instead of running interpreted.
- A guide download that is cut off part-way no longer deletes the guide of the channels after the cut; they keep their previous guide until the next complete refresh.
- Each provider can now have its own guide timezone (Settings > TV Guide > Guide time shift > Timezone) for guides whose times have no offset, so the guide stays right when daylight saving time changes.
- Daily database cleanup no longer makes a manual refresh or guide sync wait for minutes. Compaction is skipped when sync work is waiting or the disk is too full, instead of being retried over and over.
- Series episodes from an Xtream account added as an M3U link are no longer imported as thousands of separate movies. The sync now says how many episodes were skipped and suggests adding the account as Xtream Codes.
- A playlist that is briefly served without its guide link no longer removes the guide it added earlier.
- Old playlists that separate lines with carriage returns only now import instead of failing with a line-length error.
- Backslashes in playlist group and channel names, such as "Movies\Action", are kept instead of being removed.
- Movie and series A-Z lists now ignore capitals and accents, so "avatar" and "Élite" sort before "Zorro".
- Trakt history import and resume lookups across providers are faster on large libraries.
- Favorites and history saved by very old versions now appear in filtered lists and are no longer duplicated when added again.
- Changing a provider's settings while it syncs no longer resets its last-synced time or switches back to a provider you had moved away from.
- The paged watch history no longer lists titles that a resync removed and that can no longer be opened.
- A damaged live channel order file or live watch-time record no longer breaks channel ordering or recently-watched tracking; it is repaired automatically.
- Deleting a guide source while it refreshes, creating a combined playlist profile, and saving providers, groups, series and recording schedules are now safe against interruptions and can no longer delete related data by accident.
- Guide time-shift buttons and text fields in Settings no longer show an outline until focused, so the focused control stands out.
- Xtream panels that answer "null" or "false" for an empty movie, series or channel category, or for a channel with no guide, now sync instead of failing the movie and series import.
- Xtream series whose episodes are sent as one list per season now start at Season 1 instead of Season 0.
- Xtream account status is read regardless of capitals, so panels that send "active" show the account as active.
- An Xtream account expiry date given as text is read in the panel's own timezone, and "0" no longer shows as an expiry in 1970.
- The Xtream guide is no longer requested for stream 0 when a channel has no numeric id.
- A custom provider header with a character that is not allowed (such as a curly quote) no longer makes every request fail; setup already rejects it, and headers saved before that check are now ignored.
- Stalker channels whose portal answers with a short text message (such as "Geo blocked") or JSON with a byte-order mark now show the portal's message instead of a player error.
- Stalker channel switching on an unreachable portal fails after one try instead of three, so the error or the next stream variant comes much sooner.
- Jellyfin libraries containing items without an id no longer repeat or fail later pages of the sync.
- Jellyfin dates with a timezone offset are now read correctly, so "Recently added" order and series update times are right.
- Jellyfin posters load with less work per image while scrolling.
- Subtitle downloads from OpenSubtitles are capped at 10 MB, so a wrong or huge file can no longer fill storage.
- One malformed item in a Stremio add-on catalog, meta or stream list no longer makes the whole list fail; the bad item is skipped and fields like genres or cast are read even when sent in another shape.
- Stremio account errors in an unexpected format are now reported as account errors, and waiting for link approval keeps working. Stremio account and streaming-server requests share the app's network connection pool.
- When the FFmpeg audio decoder is used as a fallback, the retry allowance for that stream is only used up if playback is actually restarted.
- Scrubbing a video past a spot with no picture no longer opens a new provider connection for every preview step, which could trip one-connection accounts.
- A multicast (RTP) channel that fails to join its group no longer leaves a network socket and the multicast lock held.
- Choosing a track or quality no longer asks the system for the network type each time; the player keeps it up to date in the background, which avoids small stalls while navigating.
- Reading a live stream no longer checks the debug-log setting on every read.
- When a live stream link is renewed, playback rejoins the live edge instead of trying to keep an old position that may no longer exist.
- Adding an external subtitle during live TV no longer reconnects the stream, and a subtitle that cannot be loaded is dropped instead of stopping playback.
- A full disk during timeshift recording now closes and removes the unfinished chunk file instead of leaving it open.
- Pressing Play after playback stopped with an error now starts the stream again instead of doing nothing.
- Pressing channel up or down when the list has only one channel (or only one that is not locked) no longer restarts the stream and empties the rewind buffer.
- Pressing channel up several times while the app checks whether a recording needs the connection now moves on through the list instead of aiming at the same channel each time.
- When a channel fails and the app would switch back to the previous one, it now checks first whether that would stop a running recording; if it would, it stays put and shows a notice instead.
- MultiView no longer ignores device heat when memory is also low, so tiles are throttled correctly on a hot box.
- MultiView on 1-2 GB TV boxes no longer counts as "low memory" all the time, so tiles that were paused for load can come back.
- Changing the MultiView performance mode now restarts the tiles with the new setting instead of sometimes using the old one.
- Next-episode autoplay now waits until you have actually watched at least 5 seconds, so seeking to the end or an episode that ends at once no longer starts the next one.
- An unexpected error while getting a stream link no longer crashes the app; the player shows a translated "couldn't get a playable stream" message.
- Catch-up is no longer offered for programs that have not started yet or are older than the channel's archive.
- The low-bandwidth warning on live TV now appears after 30 seconds of slow network, however often the player reports its stats.
- The player's program list now goes back as many days as the channel's catch-up archive (up to 14 days) instead of only 24 hours.
- Episode titles in the player and on Cast ("Show - S1E2"), and the message for portals that need a different playback path, are now translated.
- The TV Guide time ruler no longer shows an earlier time squeezed against the left edge or a cut-off label at the right edge; a label that would not fit is left out and its tick mark stays.
- The TV Guide tick marks now use the theme's divider color, so they show in the light theme.
- The TV Guide, its day labels and "today" now follow a change of time zone, date or clock while the app is open.
- The in-player transparent guide overlay (built but not yet shown in the app) now keeps the channel you moved to in its header while more of the list loads, and its date follows your 12/24-hour setting.
- Live TV lists that combine several sources no longer keep asking for more channels once they hold 200 or more.
- Sports: a slower early result can no longer overwrite the fuller event list that already matched the TV guide.
- Sports: titles such as "Live at the Apollo" or "Mix x Match" are no longer read as a match between two teams; " at " and " x " count only between known team names.
- Sorting movies and series A-Z is faster on large libraries, because each title's sort key is built once instead of on every comparison.
- Jellyfin setup: a server address typed without http:// or https:// (such as 192.168.1.10:8096) now tries HTTPS and falls back to HTTP instead of failing with a security error; spaces in the address are caught, and a blank username is now rejected with a message.
- A get.php link pasted into the URL field without http:// is now set up as an Xtream provider (with movies, series and guide), and a Stalker live.php?mac= link as a Stalker portal, instead of being saved as a plain playlist.
- Stremio: installing an add-on you already have from a different link (for example after changing its settings) now updates the existing one instead of adding a second copy; its position and switches are kept.
- Stremio: moving add-ons quickly no longer loses a move, and switching a second catalog on or off while the first is still saving is no longer ignored.
- Stremio account: while waiting for you to link your account, the app now polls less often after connection errors and stops after repeated failures; Disconnect can no longer be pressed in the middle of a sync; libraries with more than 5000 items no longer fail every sync.
- Restoring a backup without its settings, or with "Keep existing", no longer switches the device's current provider; a fresh install still picks up the backup's provider.
- The app no longer shows a flash of the default theme or system language on startup; it waits up to 1.5 seconds for your saved theme and language.
- Recordings now start on time even when several are due at once while the TV box is idle: start alarms use Android's alarm-clock type, which power saving does not delay. On devices that show the next alarm, a pending recording can appear there and opens the app.
- Recurring recordings now follow a change of time zone: a daily 20:00 recording still starts at 20:00 local time in the new zone.
- Cancelling a running download now starts the next one in the queue.
- A plugin that fails to connect or stops while connecting now fails at once instead of making the app wait up to two minutes.
- Plugins are no longer started every time the app wakes up in the background for an alarm, a scheduled job or after a reboot; they are checked when you open the app, and when a plugin is installed or updated while the app is running.
- App updates: a finished download is now noticed straight away from the system's completion message, and the app checks far less often while in the background.
- App updates: a release with a lower build number is no longer offered as an update just because its version name sorts higher.
- App updates: a stopped update check is no longer recorded as a failure, and a check that keeps failing (for example on a network that blocks GitHub) stops retrying after 4 tries until the next app start.
- Trakt: scrobbles (start, pause, stop) are no longer held up by a running Trakt sync or by another scrobble waiting after a rate limit, and only one token refresh runs at a time.
- Trakt: if the app is closed in the middle of refreshing your Trakt sign-in, you are no longer signed out unless Trakt really ended the session.
- Sorting channels and categories by name now follows your language's alphabet (accented and Turkish letters sort where you expect them) and orders numbers naturally, so "Channel 2" comes before "Channel 10".
- Replay ("watch from start") is no longer offered for programs older than 7 days on channels whose provider does not say how long its archive is, unless the provider marks that program as archived.
- Xtream movies and episodes whose direct link contains spaces or brackets (for example "My Movie (2020).mkv") now keep that link instead of silently falling back to the panel URL; Stalker playback links get the same treatment.
- Devices set to Norwegian ("no", "nn") or Tagalog ("tl") as the system language now get the Norwegian Bokmål and Filipino translations instead of English.
- Trakt settings: the scrobbling and history-sync switches no longer flash "on" before your saved setting loads, and cannot be toggled until it has.
- Sync retries are now decided by the kind of error rather than by words in the error message, so unrelated failures that mention "connect", "network" or "full" are no longer retried as if they were network or busy-database problems.
- Recording waits and short-lived caches now use a clock that is not affected by the TV box correcting its time after boot, so a clock jump can no longer stretch or cut short a recording handover wait or a cache lifetime. A slow cache build no longer blocks unrelated lookups.
- Fixed a small memory leak when many per-item loads were cancelled at once (for example leaving a Stalker screen while categories were loading).
- Opening a dialog or overlay whose initial focus target is not ready yet no longer crashes the app; this covers the TV Guide dialogs, player overlays, multiview, Settings panels, search fields and the startup retry screen.
- Internal: the movie-variant quality score now matches whole tags only ("Wednesday" no longer counts as SD); it currently has no caller in the app.
- Trakt: watch history now imports automatically, right after you connect Trakt and then every 12 hours while "History import and upload" is on, so watched movies and episodes get their checkmarks without pressing Sync Now. Only titles your provider gives a TMDb id can be matched (#398).
- Trakt: your custom Trakt lists now appear in the Movies and Series tabs next to the Watchlist, each showing the titles from your library that are on that list. When a Trakt Watchlist row is turned on for Home, Home also shows rows for your first 5 lists (#381).
- On a TV, the Stremio add-ons page now scrolls as one page. Before, everything above your add-ons stayed pinned, so the list was a thin strip at the bottom of the screen, and opening the pairing QR code pushed the list off the screen completely.

## [1.2.8] Quick-fix

### Added
- Added support for XZ-compressed XMLTV/EPG feeds.

### Fixed
- Fixed crashes when opening Home, Movies, Series or Search on older Android devices by using an Android-compatible regex for grouping titles with and without Latin accents.

## [1.2.7]

### Added
- Added support for Kodi `inputstream.adaptive.drm_legacy` properties in M3U playlists, including ClearKey pairs and JWK data, DRM license URLs and headers, and manifest-provided license URLs.
- Added on-screen VOD seek feedback showing the skip direction, cumulative skip time, and the new position on the timeline.
- Added configurable grouping for duplicate VOD movies and series, with the option to keep every provider listing visible.
- Added selectable provider versions for grouped VOD titles, with audio and subtitle labels and playback preferences based on quality, freshness, reliability (movies only for now), and previous choices. Versions are listed best first: clean copies before CAM, TS and SCR, then your preferred audio language.
- Added combined episode lists for grouped series. An episode missing from the chosen version comes from the best remaining one, and you can still pick another version for each episode.
- Added a stored index of duplicate groups so grouped Movies and Series browsing stays quick on large libraries. It is built the first time you browse with grouping on.
- Added the setting "Pause downloads while playing" (Settings > Playback). Running downloads pause during playback and resume when you leave the player.
- Added a Live TV setting to reverse channel switching direction, swapping the Up and Down zap actions.
- Added playback of channels with `udp://` and `rtp://` (multicast) links, including the playlist form `udp://@:port`. The app holds a Wi-Fi multicast lock while it receives a multicast channel.
- Added a choice of provider in Live Channels setup when you have more than one; picking one doesn't change your active provider.
- Added an unsaved-changes prompt on the category lock screen: pressing Back with pending changes asks whether to save, discard or keep editing.
- Added recording while watching on accounts with a connection limit. Recording the channel you're watching shares the player's connection, so a 1-connection account can watch and record the same channel. Opening a channel that is already recording takes over the recording's connection instead of opening a second one.
- Added a prompt when switching channels would stop a recording that uses your only connection, with a choice to stay or switch and stop the recording.
- Added a prompt when a scheduled recording starts while you're watching another channel on a full account. It offers to switch to the recording's channel or keep watching, and switches after 20 seconds if you don't answer.
- Added an offer to switch channels and record when "Record now" is refused because the channel you're watching uses the account's last connection.

### Changed
- Redesigned VOD playback controls with video and audio format badges, an estimated finish time, and direct skips between chapters and episodes.
- Moved audio, subtitles, playback settings, chapters, and episodes into matching side panels. Back returns focus to the control that opened the panel.
- The aspect-ratio indicator now appears only after a manual change.
- Changed the provider guide setting "Skip" so it only skips the provider's own guide; external guide sources you added keep refreshing and new channels still get guide data.
- Playback, live rewind, recordings and Live Channels no longer write the video they stream into the app's disk cache. Each live segment used to be stored there, which wasted disk writes and pushed out the app's other cached data.

### Fixed
- Fixed recordings of the channel you're watching opening a second provider connection when the provider's stream link changed between playback and recording, which failed on 1-connection accounts.
- Fixed Trakt history sync aborting for accounts with more than 5,000 plays. Sync now reads up to 100,000 plays and waits for all pages before importing or uploading.
- Centered the VOD timeline thumb on the track and kept the track alignment stable as focus changes.
- Fixed VOD chapter markers and played progress appearing from the wrong side in right-to-left layouts.
- Kept VOD settings reachable on narrow screens and aligned seek feedback and season navigation in right-to-left layouts.
- Fixed chapter navigation when the video lists chapter starts without end times.
- Kept D-pad focus inside the VOD playback settings sheet and restored Left/Right seeking when VOD opens. While the Resume prompt is open, those keys move between the prompt's buttons.
- Applied the audio output preference during playback. Prefer passthrough tries the platform renderer first, and Disable passthrough decodes audio to PCM.
- Fixed the app crashing when a scheduled recording could not start (provider offline, unsupported stream, or recording folder unavailable); the recording is now marked as failed instead.
- Fixed Live TV channel lists that stopped loading after the first 200 channels when a category had separator rows or hidden channels.
- Fixed channel zapping, channel-number entry and the in-player category list opening parentally locked channels without a PIN. Channel up/down now skips locked channels, and direct picks ask for the PIN.
- Fixed protected categories triggering a 15-minute PIN lockout on new installs before any parental PIN had been created; the app now explains that a PIN must be created first.
- Fixed a locked-out parental PIN being reported as "Incorrect PIN" in Settings; the app now shows how many minutes remain.
- Fixed the parental PIN lockout never engaging, because the failed-attempt count was reset on every PIN check; five wrong PINs in a row now lock PIN entry for 15 minutes.
- Fixed switching to a channel whose stream link could not be fetched leaving a silent black screen; an error with Retry is now shown.
- Fixed long-running live channels stopping for good after a second brief stream drop or frozen picture; the player now recovers again once playback has been stable for a while.
- Fixed choosing a different audio language during a movie or episode switching straight back to the previous language.
- Fixed automatic provider and guide syncing staying paused after a video finished playing.
- Fixed live recordings stopping for good after a few reconnects or a single server error from the provider.
- Fixed downloads restarting from zero after a brief network drop; they now resume from where they stopped.
- Fixed being signed out of Trakt when the token refresh failed because of no network, a timeout or a Trakt server error.
- Fixed a short error playlist from an M3U provider (for example "account expired") replacing the whole channel and movie library.
- Fixed an M3U playlist with no playable entries erasing the existing channels and movies.
- Fixed M3U movies and channels whose links contain spaces or brackets disappearing, and playlists with unsupported links failing to import.
- Fixed large M3U playlists sometimes failing with a false "entry limit exceeded" error after a dropped connection.
- Fixed one movie or series with an invalid rating, duration or season number from an M3U or Xtream provider breaking the whole Movies or Series list.
- Fixed the TV guide going blank, and staying blank, when a provider or EPG source briefly sent an empty guide.
- Fixed provider guides that use times without a timezone showing no programmes at all.
- Fixed channels with Cyrillic, Arabic, Greek or Asian names showing another channel's guide.
- Fixed guides using less common XMLTV time formats importing no programmes, and sped up guide import for feeds without timezone offsets.
- Fixed backups to a file or Google Drive failing permanently after a provider removed a channel or title that was in your favorites, watch history, split-screen presets or scheduled recordings.
- Fixed importing the same backup a second time, which reported success but did not bring back favorites, groups, watch history and other saved items.
- Fixed importing a backup from an older version clearing your parental PIN and resetting your preferred audio language.
- Fixed Stremio background sync and new-episode notifications never running.
- Fixed Xtream sign-in failing with an "HTML error page" message on panels that label valid responses as HTML, or that start responses with a byte-order mark.
- Fixed wrong Xtream usernames or passwords being reported as a data error instead of a sign-in failure.
- Fixed Xtream catch-up and replay starting at the wrong time on providers whose server is not on UTC; the app now uses the server's reported timezone. Existing providers pick it up automatically on their next availability check.
- Fixed restoring a Google Drive backup during first-time setup losing your provider passwords when some restored items were still waiting for sync.
- Fixed the app crashing when installing a plugin on TVs that have no "install unknown apps" settings screen.
- Fixed being unable to cancel or back out of the connecting/syncing dialog while adding a provider.
- Fixed opening provider setup sometimes deleting imported playlist files that saved providers still use.
- Fixed Live TV showing an empty channel list after a category search or quick filter was cleared.
- Fixed Live TV channel-loading errors having no way to retry; a Retry button now appears and re-selecting the category reloads it.
- Fixed the TV guide reopening on an old or far-future time instead of the current time.
- Fixed PIN prompts in Live TV, the guide, Movies, Series, Search, multi-view and Stremio saying "Incorrect PIN" when no parental PIN exists or during a lockout.
- Fixed the menu and top bar sometimes stopping responding after fast D-pad navigation followed by Back.
- Fixed the "Last watched live" and "First favourite live" landing options not starting the channel at launch.
- Fixed Back after opening the app from a launcher tile, link or search ending on an endless loading screen.
- Fixed links and imported files reopening after rotating, changing theme or language, or returning to the app from Recents.
- Fixed a memory spike and slowdown on every launch on Android TV boxes that never set StreamVault up as a Live Channels source.
- Fixed crashes when StreamVault was opened from an outdated or malformed launcher tile or another app.
- Fixed a provider edit with a wrong password being retried in the background every hour and stopping that provider's catalog and guide from refreshing, and long provider edits being started a second time in the background.
- Fixed large movie or series categories and long favorites lists crashing or failing to load on Android 11 and older devices.
- Fixed skipping, missing or failing one episode of a daily or weekly recording ending the whole recurring series.
- Fixed combined playlists showing the wrong guide, catch-up, recordings and recent channels after switching to a channel from another source.
- Fixed picking a channel from the Recent row doing nothing when it belonged to another group.
- Fixed pressing Up or Down during a catch-up replay switching to another live channel and losing the replay.
- Fixed browsing another group in the channel list showing a false "Channel not found" message and breaking channel up/down and Retry.
- Fixed saved multi-view presets opening parentally locked channels without the PIN.
- Fixed live rewind stopping a moment after resuming from pause; playback now continues from where you paused and moves back to live when it catches up.
- Fixed the previous channel starting again in the background after changing channels or leaving the player while watching behind live.
- Fixed live rewind opening a second connection to the provider on MPEG-TS channels, which could cut playback on single-connection accounts.
- Fixed the pause button doing nothing or responding slowly on live channels while rewind was still preparing.
- Fixed the Live TV channel list jumping back to the top and losing focus when a favourite was removed or a sync changed category counts.
- Fixed the TV guide dropping back to the first 60 channels and losing focus after changing the time, refreshing, or a background update.
- Fixed Movies and Series briefly showing "No movies" or ignoring Load more after switching categories quickly.
- Fixed series details opening on Specials and suggesting a special as the next episode for unwatched series.
- Fixed Search showing channels you had hidden, and channels from hidden Live TV categories.
- Fixed the Recent channels count in the sidebar stopping at 12 while the list showed more.
- Fixed A-Z sorting placing accented titles after Z and "10" before "2".
- Fixed guide time markers landing at :15/:45 in time zones with quarter-hour offsets.
- Fixed sports events just after midnight on New Year's Day not finding their channel.
- Fixed a possible crash when opening a series whose provider lists the same season twice.
- Fixed Stalker categories failing to load on portals that don't report a page size.
- Fixed Stalker portals with a zero or past expiry date logging in again on every request, which slowed syncing.
- Fixed Xtream movies being missing from or misordered in "Recently added" when combined with other providers.
- Fixed M3U channels without a title after the comma being silently dropped.
- Fixed Jellyfin movies and episodes being transcoded by the server instead of played directly.
- Fixed playback not restarting when you pressed pause and then play while a channel was reconnecting.
- Fixed the audio passthrough setting having no effect until the app was restarted.
- Fixed some channels showing "Access denied" or "Server error" when the real problem was their audio or video format.
- Fixed the quality prompt coming back and pausing playback when the Wi-Fi signal changed.
- Fixed live HLS channels stopping with a codec error after one bad segment, and Dolby audio dropping to stereo after a video decode error.
- Fixed movies and episodes in .ts format restarting from the beginning after a connection problem.
- Fixed some channels whose links have no file extension failing to start.
- Fixed live rewind silently stopping recording when the server closed the connection.
- Fixed scrubbing through a movie interrupting playback on single-connection accounts.
- Fixed unmuting starting a paused video.
- Fixed live channels rebuffering each time the subtitle timing was adjusted.
- Fixed live channels reconnecting by themselves when the TV box's clock adjusted itself just after start-up.
- Fixed downloads restarting from zero after the app was closed or killed by the system.
- Fixed paused downloads that could never be resumed after the app restarted during a retry.
- Fixed the download notification getting stuck, and downloads stopping in the background after Resume.
- Fixed downloads of titles with very long or unusual names failing immediately.
- Fixed the Downloads screen confirming deletes and resumes that had failed, and showing a raw folder address.
- Fixed recordings causing heavy storage writes and notification churn that could make playback stutter or recordings fail on low-end TV boxes.
- Fixed recordings with the same name overwriting each other, and non-Latin channel and programme names turning into underscores.
- Fixed recurring recordings being skipped as conflicts although the device could record both programmes.
- Fixed retrying a recurring recording using the wrong time window and creating duplicate future recordings.
- Fixed a rare case where one recording could be captured twice into the same file and could not be stopped.
- Fixed "Record now" failing on devices without exact alarm permission.
- Fixed recordings interrupted by a reboot or app update not recording the rest of the programme.
- Fixed Trakt history sync adding a second play for movies and episodes that were already scrobbled.
- Fixed cancelled recordings losing their recorded size.
- Fixed one broken external EPG source stopping new or renumbered channels from getting guide data.
- Fixed changes to an EPG source's timezone or URL having no effect until the remote file changed.
- Fixed hiding a live category permanently deleting manual EPG matches for its channels.
- Fixed duplicate overlapping Stalker guide downloads when automatic sync and background guide refresh ran together.
- Fixed Stalker portals without bulk guide support showing guide data for only a small, unchanging set of channels.
- Fixed very large provider guides importing programmes for channels you don't have, and showing a wrong "200 MB" size limit.
- Fixed external guide channels not matching when the channel ID differs only in letter case or the guide doesn't list the channel separately.
- Fixed background guide refreshes not retrying after errors such as "Host not found".
- Fixed restores dropping watch progress or protection for one of two episodes that share an episode number in different series.
- Fixed restores merging or dropping custom groups that had the same name.
- Fixed "Replace existing" restores that could delete existing favorites, history or scheduled recordings when restoring one item failed.
- Fixed "Replace existing" restores turning members of old custom groups into extra or duplicate favorites.
- Fixed imports changing provider settings, EPG sources and related data when "Providers" was unticked.
- Fixed "Move to Live TV/Movies" failing for items that were both a favorite and in a custom group.
- Fixed slow restores of large libraries and restore history growing without limit.
- Fixed phone pairing failing, and sometimes creating duplicate providers, when a provider was still being added as the 5-minute pairing window ran out.
- Fixed Settings offering to install an update that was already installed, and removed the leftover update file.
- Fixed a new parental PIN being saved after a single, possibly mistyped, entry; you now confirm it, and the lockout message explains how to reset it.
- Fixed Back silently discarding a provider you were adding or editing.
- Fixed the pending category-lock count staying too high after some changes failed to save.
- Fixed "Open in StreamVault" from the Live Channels app opening Home instead of playing the channel.
- Fixed locked or hidden channels and titles showing and playing in Live Channels and appearing in the home-screen Watch Next and Continue Watching rows.
- Fixed DRM-protected channels failing in the Live Channels app while playing in StreamVault.
- Fixed automatic sync and playback-quality settings possibly resetting after an app update.
- Fixed Continue Watching and Watch Next going empty after watching many live channels.
- Fixed the order of the home-screen Continue Watching row.
- Fixed the app freezing briefly when opening a backup file shared from another app.
- Fixed StreamVault being hidden from Ethernet-only TV boxes in app stores that filter by hardware features.
- Fixed "last channel" jumping to an unrelated channel after you switched category.
- Fixed the Recent row and the category list going stale after the first channel change.
- Fixed a channel's zoom setting carrying over to the next channel.
- Fixed a playback error panel staying on screen after switching to a working channel.
- Fixed the Retry and Back buttons on a playback error being unreachable with the remote.
- Fixed Retry on add-on streams losing required headers and add-on subtitles.
- Fixed Record during a replay recording the archive instead of the live channel.
- Fixed returning to the player restarting the first channel or episode.
- Fixed number entry opening the wrong channel when numbers repeat or are hidden.
- Fixed OK on the current channel restarting it and clearing the rewind buffer.
- Fixed the previous channel's programme briefly showing on a new channel.
- Fixed audio continuing after dismissing the picture-in-picture window.
- Fixed Split Screen restarting every tile on an edit and using the wrong connection limit.
- Fixed changing channel while casting playing on the phone, and playback staying paused after casting ended.
- Fixed typed channel numbers being invisible while the controls were open.
- Fixed a stale title and guide during replays.
- Fixed recording, download and reminder notifications showing English text in other languages, and failure alerts for different recordings on the same channel replacing each other.
- Fixed recordings that ended early showing a blank failure reason.
- Fixed the in-app language setting not applying to messages, notifications and TV home-screen rows, which stayed in the system language.
- Fixed the "could not open your library" screen being English-only and opening without a focused button.
- Fixed the Live Channels setup screen being English-only and showing raw error messages.
- Fixed update, plugin and app setup messages that appeared only in English.
- Fixed provider setup, backup and restore, combined sources, parental controls, plugin install and speed test messages appearing only in English.
- Fixed filter and sort chips, group and category messages, error states and guide labels in Live TV, the guide, Movies, Series and Favorites appearing in English in other languages.
- Fixed playback and Split Screen messages, notices and labels appearing in English in other languages.
- Fixed playback errors, rewind status and audio/subtitle track names showing in English in other languages.
- Fixed remaining English-only text in Settings (Google Drive backup, guide sources, provider details, recording status) and provider setup (Stalker options, guide and logo policies).
- Fixed DASH live rewind never starting for streams that declare their segment timeline at the adaptation-set level.
- Fixed some live channels starting slowly because their stream ID or token happened to contain "4k" or "2160".
- Fixed false "video stalled" errors on live TV when the video surface was briefly detached.
- Fixed M3U playlists served as .gz with gzip transfer encoding failing to import.
- Fixed channels with timeshift="0" being shown as having catch-up.
- Fixed garbled accents in Xtream categories and guide text on Latin-1 panels.
- Fixed plus signs in KODIPROP license header values being turned into spaces.
- Fixed Xtream guide times being shifted by the server's timezone offset.
- Fixed the "now playing" title flipping between overlapping programmes.
- Fixed bilingual guide data showing the second language instead of your device language.
- Fixed large channel guides not updating after a guide refresh.
- Fixed outdated playlist guide sources staying active after the playlist changed.
- Fixed the remote's separate Play, Pause, Fast-forward, Rewind, Next and Stop keys doing nothing during playback.
- Fixed the in-player channel and category lists jumping back to the playing item while you were browsing.
- Fixed short programmes in the TV guide overlapping their neighbours and making D-pad navigation skip or jump.
- Fixed the TV guide returning to the wrong category or time window after playback.
- Fixed protected episodes losing their protection when a series' details refreshed.
- Fixed restoring an older backup failing completely when it contained options that no longer exist.
- Fixed Trakt losing the "watched" mark for a finished movie or episode after a rate limit.
- Fixed history webhooks giving up within a minute when the receiver restarted or Wi-Fi dropped briefly.
- Fixed downloads that ended early on servers without a file size being marked complete.
- Fixed the Xtream setup form rejecting servers typed without http:// and full playlist links pasted from your provider.
- Fixed edits to a provider being lost when the screen restarted, and set initial focus on the provider form.
- Fixed downloaded plugin installers piling up on storage, and the phone pairing QR code now says when it has expired.
- Fixed screen readers announcing an internal label on every main screen.
- Fixed one bad channel stopping the Live Channels list from updating.
- Fixed daily data maintenance never running on TV boxes.
- Fixed the "Recent Activity" sort in Movies, Series and VOD ordering by watch count; it now shows the most recently watched titles first, with never-watched titles last.
- Fixed a failed backup import leaving some settings (view modes, featured rows, guide density, multi-view performance) changed instead of returning them to their defaults.
- Fixed automatically played next episodes showing no measured bitrate and using shorter network timeouts than an episode started normally.
- Fixed M3U channels and movies listed in several groups showing up in only the first group.
- Fixed programme reminders firing at the old time or for the wrong show after the TV guide moved or replaced a programme.
- Fixed very large Stalker portal categories failing to load at all; the first part is now shown with a warning that not every item could be loaded.
- Fixed favorites, watch history and per-channel settings being lost when a provider sync removed an item and later added it back; they are now re-attached automatically and kept for 30 days while the item is missing, and only removed after a later sync confirms it is gone.
- Fixed favorites, watch history and per-channel settings being lost when a provider renumbered an item; they now re-attach to the single matching new item by link, TMDB id, title or season and episode.
- Fixed M3U favorites, watch progress and playback preferences being lost when a playlist rotated its link tokens or renamed a channel that has no tvg-id. Existing M3U providers are converted once, automatically, on their first sync after updating.
- Fixed movie and series categories that share a name (for example two "Action" categories) merging into one shelf with the wrong count, and "See all" opening only one of them; the group, item and pick counts on those screens are now translated too.
- Fixed long or back-to-back recordings and downloads being cut off by Android 15's 6-hour background limit. Downloads now run as user-initiated transfers on Android 14 and later, and a recording that hits the limit keeps what it recorded and explains why it stopped. The app also warns when a schedule would go past the daily allowance.
- Fixed garbled text in the recording scheduler and "recording scheduled" messages in about 20 languages, including Arabic, Russian, Japanese, Korean, Hindi and Thai.
- Fixed live rewind stopping on HD channels when its storage limit was reached; the oldest part of the buffer is now dropped instead, and pausing or rewinding no longer copies the whole buffer.
- Fixed live rewind on HLS channels duplicating content after ad breaks, failing on encrypted, fMP4 or separate-audio streams, and downloading the whole replay window when it started.
- Fixed favorites and history from a backup never being restored for Stalker portals whose MAC address contains letters.
- Fixed a backup restore that was started before updating, or a provider edit still pending, possibly not being recognized after updating to a release build.
- Fixed plugin install errors such as "HTTP 404" disappearing from the Plugins screen immediately.
- Fixed recordings that lost their connection being reported as a sign-in problem, and recordings over the provider's connection limit now say so.
- Fixed some playback errors reading "No decoder available for codec null".
- Fixed Automatic decoder mode retrying video decoders that had already failed on the device; it now falls back to the next decoder.
- Fixed live rewind on HLS channels opening a second connection to the provider while you watch live, which could hit single-connection accounts.
- Fixed live rewind on MPEG-TS channels jumping or freezing at points where the stream reconnected.
- Fixed live rewind on DASH channels having no audio.
- Fixed the player not reopening the channel or episode you were watching, at the same position, after Android closed the app in the background.
- Fixed pending downloads not continuing after a device restart or app update until the app was opened.
- Fixed guide refreshes locking the database while the new guide was installed; a failed refresh keeps the existing guide.
- Fixed guide sources added from a playlist being tracked by name, so a renamed one was never removed when the playlist dropped it. Guide sources you added yourself are never removed by a playlist sync.
- Fixed sports session names (such as "Round 3" or "Main Card") and unnamed seasons ("Season 2") always appearing in English.
- Fixed opening the guide from a link sometimes showing your last saved view instead of the requested category and time.
- Fixed Live Channels refreshes loading the whole channel list into memory; only channels that changed are now updated.
- Fixed Live Channels setup changing the app's active provider. The TV input keeps its own provider when none is active.
- Fixed untitled episodes showing "Season N Episode N" in English and playlist guide sources showing "Playlist EPG N"; both now appear in your language.
- Fixed releasing OK after a long press also activating a button in the menu that had just opened. This closed the "Remove from Continue Watching" prompt for movies and series before you could choose, and could trigger the first action in category, channel, guide, search and saved-item menus.
- Fixed search finding no live channels, movies or series for words containing certain letters, including Arabic أ, إ, آ, ؤ and ئ, Russian й and ё, accented Greek and Vietnamese letters, Japanese kana with voicing marks, and Korean text.

## [1.2.6]

### Added
- Added optional playback webhooks for movies, episodes and live TV, with start, pause, resume, stop, periodic progress and watched-threshold events, including known external IDs and separate series identities.
- Added Settings → App & Remote → Playback webhooks with up to four named destinations, custom authentication headers, event and content filters, configurable progress intervals and watched thresholds, payload previews, native test events and delivery diagnostics. The feature is off by default and localized across all 38 advertised locales.
- Added encrypted webhook configuration excluded from backups, independent destination delivery, expiring real-time updates and recoverable history delivery with bounded retries.
- Added native JSON for home automation and custom receivers, plus Jellyfin and Yamtrack payload formats. Yamtrack episodes require actual episode IMDb/TVDB IDs; standalone Watcharr integration is not supported. See the [playback webhook guide](PLAYBACK_WEBHOOKS.md) for setup and receiver limitations.
- Added URI-safe deep links for movies, series, episodes and live channels, allowing Android TV launchers to open details or start playback with resume or start-over behavior. See the [external launcher integration guide](EXTERNAL_LAUNCHER_INTEGRATION.md).
- Added a Favorites preview channel for supported movies, series and live channels, with reactive updates, saved ordering, localized metadata and links that open the selected item.

### Changed
- Separated selected and focused states across navigation, Live TV, Movies, Series, Search, Settings and dialogs, with shared control styles, focus rings, and initial Play focus on movie and series detail pages.
- Unified the playback channel and category browsers with matching compact panels, readable channel and category names, quieter archive indicators, and consistent selected and focused states across themes and right-to-left layouts.
- Moved Adjust EPG Match from Guide Options into the TV Guide channel long-press menu, where it applies to the selected channel.
- Restored the top featured card in the Modern Movies and Series libraries with independent settings for Hidden, Latest releases, Recently added (movies) / Recently updated (series), Continue watching, Feeling lucky and For you. Series also offers Up next, advancing at 90% completion or after an explicit watched mark. Recommendations use local genre affinity from history and the connected Trakt watchlist.
- Added Favorites and custom-group actions to movie and series posters in the unified VOD tab's long-press menu.
- Added a Continue Watching shelf to unified VOD and long-press removal across VOD, Movies and Series, including the Classic Movies and Series in-progress views. Confirming removal clears saved playback progress.

### Fixed
- Fixed the playback channel browser showing an empty or previous playlist for user-created groups, including the first custom group, and failing to recognize switches between custom groups.
- Restored Left from the playback channel list opening Categories, while Back closes the browser.
- Fixed Stalker movie and series indexing getting stranded after expired sessions or temporary failures; retries preserve page checkpoints, honor throttling cooldowns without spending category retry budget, and recover recognized legacy transient failures.
- Fixed transient Stalker guide failures being recorded as unsupported, which could suppress later forced guide refreshes.
- Improved Xtream recovery for partial category failures, including action-level HTTP 403 responses, by retrying from the saved category cursor while keeping account authentication errors terminal; catalog and XMLTV Retry-After deadlines now persist across restarts.
- Fixed completed movies and episodes with no autoplay next item remaining on the final frame; playback now returns to the originating detail or, for direct local-catalog playback, opens the matching movie or series detail.
- Improved OpenSubtitles searches for provider titles containing numbering or subtitle tags, with ID-first matching and a cleaned-title fallback.
- Fixed SMB3 recording storage setup failing with "Session setup failed" in release builds by retaining the AES-CMAC provider required for SMB signing, alongside the existing MD4 authentication support.
- Fixed hidden movie and series categories appearing in search results and Recently Added sections; fresh previews now exclude hidden categories before applying their result limit.
- Fixed Live TV categories with more than 200 channels stopping at the first page; counts now show the full category total and scrolling loads the remaining channels.

## [1.2.5]

### Added
- Added Live TV category and channel ordering for individual providers and combined profiles, with manual arrangements, alphabetical sorting, and recently or most watched channels.
- Added QR pairing to reorder and pin Live TV categories and arrange their channels from a phone, with multi-select, position controls, undo and redo.
- Added backup and restore support for category and channel order, including safe migration of existing combined profiles.
- Added a redesigned Live TV overlay for Android TV with channel and programme information, a single D-pad action row, and on-screen DVR controls for rewind, play/pause, forward and jump to live.
- Added Live TV subtitle and audio side sheets on Android TV, including subtitle tracks, real-time translation, subtitle delay and loading subtitles from the device.
- Added localized "Closed Captions" naming for in-band CEA-608/708 caption tracks, numbered when a stream has more than one.
- Added per-channel M3U request headers from Kodi/Xtream-style `url|Referer=...&User-Agent=...` suffixes, plus playlist-level and per-entry `user-agent` attributes, so channels that require a Referer or custom User-Agent can open.
- Added Stremio add-on subtitle and Cast request-header messages across all 38 advertised locales.

### Changed
- Automatic sync now runs during playback and recording by default; the existing setting can still defer it, and saved preferences are preserved.
- Live TV subtitle, audio and delay menus now open in the same end-edge side sheet as More, and the overlay idle timer pauses while a side sheet is open.
- Raised the default Live TV overlay timeout from 4 to 6 seconds.
- Recording action labels now use higher-contrast text and TV-readable typography.
- Refined Turkish localization for Android TV, including IPTV/EPG terminology, plural and percentage formatting, and shorter labels for TV layouts.

### Fixed
- Fixed low-memory VOD playback ignoring explicit MEDIUM or LARGE buffer duration preferences; AUTO keeps its conservative low-memory policy.
- Fixed manual Stalker and Xtream movie and series sync resuming an unfinished scan without revisiting already scanned categories; manual refresh now starts a new scan and reloads categories.
- Fixed Xtream EPG indexing getting stuck after an interrupted sync by recovering orphaned workflow phases and persisting the result of forced EPG retries.
- Improved Stremio account sync for large libraries by processing imports in batches, preserving partial progress for retries, and adding privacy-safe failure diagnostics. Failed syncs no longer update the last successful sync time.
- Fixed Live TV overlay focus and Back handling on Android TV: Back and Info close an open tray before the overlay, focus returns to the pill that opened it, and focus no longer resets when buffering changes the track lists.
- Fixed the Live TV side-sheet channel line reordering in right-to-left languages, and added a localized empty state when the audio sheet has no tracks.
- Fixed downloads remaining pending indefinitely after repeated temporary failures; the final retry can now run and report a failure if it does not succeed.
- Fixed the TV Guide showing no channels or stopping early when hidden categories occur before visible channels; guide controls now remain available in the empty state.
- Fixed TV D-pad navigation getting trapped in Search, Guide category filter, and Category Controls fields; arrow keys now move the cursor within text and move focus to adjacent controls at text boundaries.
- Fixed TV Guide focus returning to the first channel after leaving full-screen playback or loading more channels; the guide now restores the playing channel and keeps focus while paging.
- Fixed TS and HLS recordings ending before their scheduled stop being reported as complete; early stream ends are retried and failed captures retain non-empty partial output for playback.
- Fixed recording stop and foreground-timeout races overwriting terminal status, and made saved partial recordings playable from the recording browser.
- Fixed Xtream live recordings being classified from stale container metadata instead of the resolved stream URL, which could select the HLS recorder for an MPEG-TS stream and leave a zero-byte recording.
- Fixed downloaded external subtitles not being recognized or auto-selected when Media3 prefixes their track IDs during source merging.
- Fixed TV focus jumping to Home when opening Downloads or switching Series and Movies to Saved/full-library browsing; focus now returns to screen content, with the active tab as a fallback.
- Fixed M3U entries that pass request headers as Kodi/Xtream-style `url|Referer=...&User-Agent=...` suffixes being rejected during import instead of applied at playback.

## [1.2.4]

### Added
- Added app-wide text sizing controls, defaulting to 100%, with options to follow the device setting or choose a custom size from 80% to 150%.
- Added Trakt sign-in choices for browser authorization or device-code approval from a phone, with a QR code and encrypted recovery of pending approvals.
- Expanded Stremio catalog support for live TV and custom media types, configurable catalog filters, add-on discovery, and an in-app programme guide.
- Added Stremio account device linking, encrypted local credentials, linked add-on imports, and two-way library and viewing-progress sync, including watched episode state.
- Added Home Continue Watching, Recently Watched and Up Next, Android TV Watch Next integration, resume/start-over/dismiss actions, library sorting, and season/show watched controls. Dismissed progress is preserved in backups.
- Added per-series release tracking, an upcoming episode calendar, and periodic background notifications for new episodes.
- Added support for Stremio stream metadata, inline and add-on subtitles, activity events, torrent handoff, external playback, and IPFS/IPNS HTTP gateway URLs.
- Added an optional Stremio Service connection for archive, FTP and Usenet streams. The service runs separately from the Android app.
- Added Stremio item deep links and localized new account, viewing and notification content in all 38 advertised locales.

### Changed
- Stremio library and playback history now retain add-on identity and exact video IDs across navigation, resume, backups and Android TV Watch Next.
- Stremio live TV catalogs and programme guides are available under Extensions; they do not become IPTV provider channels in the main Live TV tab.

### Fixed
- Fixed Trakt sign-in staying pending when the browser does not return to StreamVault by adding a direct app handoff fallback.
- Fixed Xtream movie and series refresh recovery: failed categories no longer loop without progress, retries resume from saved checkpoints, Settings returns control after work is queued, and deleted VOD items are reconciled only after a complete successful refresh.
- Fixed archive seeks through Stremio Service by preventing an extra response byte from corrupting later requests on a reused connection.
- Fixed VOD player controls disappearing while navigating with the remote; the idle timer now restarts after each key press.
- Raised XMLTV ingestion limits for very large feeds to 2 GiB downloaded and 4 GiB decompressed while keeping parsing streamed.
- Fixed torrent playback on Android devices with 16 KiB memory pages by updating bundled native libraries.
- Fixed SMB recording playback by avoiding provider-stream resolution for app-private recording URIs.
- Fixed the EPG phone pairing panel title and explanatory text rendering black in dark mode; its text now follows the active theme colors.

## [1.2.3]

### Added
- Added support for launcher shortcuts to open the Downloads screen directly.
- Added backup export selection so you can choose which sections to include when saving, sharing, or uploading a backup to Google Drive.
- Added QR-based phone setup for EPG sources and Stremio add-ons, so their URLs can be submitted from a phone on the same local network.
- Added recognition of Brazilian Portuguese sports listings, including matchups, broadcast notes, and Brazilian and South American competitions.

### Changed
- Improved M3U catch-up playback by preserving playlist replay modes and time corrections, supporting additional replay URL formats, and adding a configurable fallback query format. Eligible past guide programmes can now play when replay is advertised but the archive window is unspecified.
- Channel, movie, series, and VOD category searches now ignore Latin accents (for example, “café” matches “cafe”). Existing catalogs upgrade automatically, with their content preserved.
- Reduced HLS playback allocations and released obsolete live-stream cache data while preserving resources needed by playback and shared recordings.
- Reduced background UI work during playback by stopping hidden playback controls from collecting state updates; reopening controls and open settings or chapter sheets continue receiving current values.
- Improved playback interruption diagnostics to distinguish rebuffering from dropped frames and track interruption durations more accurately.
- VOD timelines can now be scrubbed with the D-pad in 10-second steps; holding a direction previews repeated seeks, and releasing applies the selected position.

### Fixed
- Fixed live TV continuing to play in the background after leaving the player, including when exiting while a channel was still loading. Playback and the Android media session are now released immediately, and abandoned Home or Guide previews are closed.
- Fixed Hardware Only video decoding being overridden after live TV stalls; recovery now preserves explicit audio and video decoder settings and excludes software video decoders in Hardware Only mode.
- Fixed channel numbers appearing in Guide Favorites views and selected-channel details when Live TV numbering is set to Hidden.
- Fixed external subtitles disappearing after playback retries, reconnects, buffering, or when replaying a movie: attached subtitles are restored with the rebuilt source, downloaded OpenSubtitles files are kept in durable app storage and remembered for that movie, and replaced subtitle files are cleaned up.
- Fixed M3U catch-up URL generation for legacy date placeholders and additional provider path/query styles, and stopped offering archive playback when the configured fallback cannot build a URL.
- Fixed the player showing a generic recording error when Android alarm access is missing; it now explains how to enable access and retry.
- Fixed the temporary torrent cache clear action to confirm when the cache was cleared successfully.
- Fixed deleted downloads leaving partial files behind after earlier failed attempts.
- Fixed TV remote navigation on Downloads so playback and delete actions, confirmation buttons, and items remain reachable and focused.
- Fixed interruptions during on-demand playback when an idle connection closes, by retrying the interrupted download in place.
- Fixed Android TV guide publication failing when the platform rejects SQL filters on programme queries.
- Fixed eligible live MPEG-TS channels remaining unavailable after an Android TV-input video surface was recreated; playback now makes one safe recovery attempt.
- Fixed interrupted Stalker guide downloads being marked fresh and losing automatic retry; useful partial guide data is retained until a complete refresh succeeds.
- Fixed automatic guide refreshes stopping after temporary HTTP errors such as 429 and 503; they now retain cached guide data and retry, while authentication failures remain terminal.
- Fixed a Sports tab crash on Android 11 when initializing Brazilian Portuguese EPG title parsing.
- Fixed HLS playback failing on master playlists with `EXT-X-MEDIA` rendition tags missing the required `NAME` attribute.
- Fixed some more backup and restore bugs.
- Fixed sports listings ending in `- VT` appearing as scheduled matches instead of replays, and localized the new league names in Sports.
- Fixed automatic background EPG refreshes and freshness-repair jobs ignoring the defer-while-busy preference during playback, while preserving manual refreshes and explicit overlap settings.
- Fixed M3U guide imports already in progress continuing after playback starts; they now defer safely, retain existing guide data, and can retry after playback stops.
- Fixed automatic Xtream bulk live-channel imports continuing during playback; they now yield safely and can retry when idle without replacing the existing channel list with partial data.
- Fixed Stalker automatic indexing missing live playback from the same provider when deciding whether to defer background work.
- Fixed Android TV-input playback not being recognized by background-sync scheduling, allowing automatic catalog and guide work to run despite defer-while-busy settings.
- Fixed incorrect frame-rate estimates for streams with missing frame-rate metadata or rounded video timestamps.
- Fixed repeated live HLS rebuffering in manual buffer modes when playback started too close to the live edge.
- Fixed long pauses between reads in Medium and Large buffer modes causing idle-sensitive live MPEG-TS connections to close.
- Fixed raw MPEG-TS H.264 picture freezes caused by header-only decoder samples with duplicate timestamps.
- Improved bounded recovery from temporarily unavailable or expired live HLS media segments while preserving terminal authentication errors.
- Fixed optional HLS subtitle loading blocking audio/video prefetch on affected live streams.
- Fixed live streams remaining stuck before the first frame by allowing one recovery attempt and reporting failure if startup still cannot complete, including Android TV-input playback.
- Added one bounded recovery attempt when an eligible live MPEG-TS stream ends unexpectedly, including Android TV-input playback, while preserving normal end-of-playback behavior for finite content.
- Fixed shared HLS recording restarts losing required encryption keys or initialization data.
- Fixed SMB recording setup failing on authenticated shares in release builds by retaining the MD4 support required by NTLM during code shrinking.

## [1.2.2]

### Added
- Added default-on content frame-rate matching for video playback, with a Playback setting to turn it off and device-supported display refresh-rate switching for smoother motion.
- Added provider connection checks to Settings → Providers, separate from sync state and **In use**, with Online, Unavailable, Authentication required, and Unknown statuses, a last-checked time, and a manual recheck action. Checks run when the section opens and refresh when results are more than five minutes old.
- Added time-based recording scheduling so live channels without EPG data can be recorded for a chosen start time and duration, with daily and weekly repeat options, from the player's recording menu.

### Changed
- Stalker setup now proceeds with HTTP portals without transport consent warnings.
- Improved Stalker catalog sync for large libraries with bounded, resumable movie and series indexing that runs in parallel by default, optional Movies first or Series first ordering, and EPG work that can proceed independently.
- Localized player recording notices and EPG recording messages across all supported locales.
- Xtream series details now refresh every six hours and Stalker series details every 24 hours instead of every 14 days, so newly aired episodes appear promptly and incomplete episode caches repair themselves.
- Reduced peak memory during large M3U syncs by using staged database keys for duplicate detection and paged series reconciliation; Xtream and Stalker sync paths are unchanged.

### Fixed
- Fixed Stalker setup interruptions from redundant transport warning popups; transport retries now continue automatically, with any unresolved challenge shown inline.
- Fixed the backup restore sync dialog using mismatched colors; its surface, text, and checkbox now follow the active app theme, and **Sync selected** stays disabled until a provider is selected.
- Fixed Live TV remaining stuck loading after deleting a provider and adding another by clearing and validating the saved active source.
- Fixed missing episodes from providers that return nested episode arrays or season-keyed episode maps, which were previously skipped and left series with no episodes.
- Fixed episodes disappearing when an episode's optional metadata block arrived in an unexpected shape: the episode is now kept and only the metadata is skipped.
- Fixed series pages that stayed empty after a failed details request: a failure with no cached episodes now shows a localized error, and a series with no episodes shows a localized empty state.
- Fixed grouped series with multiple versions: a failed version switch now keeps the current version on screen and reports the failure, the preferred version is saved only after it loads, and a series whose version fails to load now offers the other versions on the error screen.
- Fixed selected subtitles reverting to off by saving track details before track-list refreshes and keeping the player's active preference in sync with manual selections.
- Fixed a compile failure in the recording-by-time dialog that prevented the app from building after the recording scheduling update, which also blocked Settings backup export and import.
- Fixed audio stopping after a while.
- Fixed the player crashing when scheduling a recording (Schedule, Record Daily, or Record Weekly): the recording coordinator called itself instead of the scheduling use case, causing a stack overflow.
- Fixed the notification permission prompt running the recording action before the permission result was known.

## [1.2.1]

### Changed
- Removed Trakt badge from player when not logged in.
- Crash diagnostics now retain the five most recent reports, removing the oldest as new reports are saved.

### Fixed
- QR pairing now routes Xtream `get.php` URLs with embedded credentials through the same URL setup flow as manual entry.
- QR pairing now shows provider-specific setup errors, and presents Stalker transport or verification review as a continue-on-TV state with native setup dialogs.
- Fixed aspect ratio button causing crash in VOD.
- Fixed provider observation and switching crashes on devices where saved credentials cannot be decrypted by using redacted provider projections and returning credential errors from guide fallback requests.
- Fixed credential encryption fallback changing key sources after an update: an existing software key remains preferred, encryption retries with the alternate key when either cipher fails, and provider credentials recovered through the alternate key are re-encrypted with the preferred key.
- Fixed Settings Sync Now for Xtream providers so movie and series indexing is not cancelled by a competing section request, and progress remains visible until indexing finishes.
- Fixed automatic sync for existing providers after upgrade: catalogs that predate the updated sync engine are caught up, and overdue checks are requested when the app opens or returns to the foreground.
- Fixed scheduled index work when sync policies change, pending Live sections, and rebuilding an index for all provider sections.
- Fixed complete M3U refreshes and manual guide sync so they reconcile the selected catalog sections and fetch fresh guide data.
- Fixed Stalker VOD refreshes to invalidate completed category caches so newly added movies and series can be fetched.

## [1.2.0]

### Added

- "Saved quality limits" in Settings > Playback lists every limit saved for a provider, channel, movie or series, so you can remove one you forgot.
- Added responsive portrait layouts across app tabs, with icon-only bottom navigation and a menu for additional destinations, while preserving the existing landscape TV layout.



- Added a Sports tab populated with events from the EPG.
  - Added support for built-in and custom sports API providers in Sports settings.
- Added a localized security warning to QR phone pairing that explains provider credentials are sent unencrypted over the local network.
- Clarified Extensions navigation and plugin installation actions, added Stremio onboarding, and replaced its blanket parental gate with an independent Hide Stremio Add-ons option under Privacy (off by default).
- Added native Stremio add-on support with manifest URL installation, catalog browsing, cross-addon metadata/stream/subtitle resolution, direct and debrid HTTP(S) playback, resume history, and downloads for offline playback managed from the Downloads tab. Plugins and Stremio Add-ons are grouped under the Extensions navigation item.
- Added Trakt account integration with secure sign-in, playback scrobbling, watched-history sync, watchlist and rating actions, custom lists, and Trending and Popular discovery matched by TMDB ID, with translated UI across supported locales.
- Added six selectable UI themes: Forest, Sunset, Ocean, Rose, AMOLED Black, and Vintage.
- Added OpenSubtitles search and subtitle downloads for VOD playback.
- Added loading local SRT subtitle files from the device during VOD playback.
- Added VOD subtitle settings for delay adjustment and reset, font size, and black background transparency, with an appearance preview and saved size and background preferences.
- Added pinned subtitle languages so the pinned languages appear first, in the chosen order, in provider and OpenSubtitles subtitle lists; pinning only changes ordering, missing pinned languages are ignored, and the list is saved with settings and included in backups.
- Added Previous and Next episode controls to the VOD overlay for series playback.
- Added temporary automatic quality reduction for supported adaptive streams when decoding struggles, with gradual restoration and respect for manual quality choices.
- Added playback quality controls with Auto, Data Saver, Balanced, and Custom profiles; resolution and bitrate limits by connection, provider, and title; temporary and saved limits; a playback prompt when no available rendition meets those limits, with a one-time override where allowed; and portable backup and restore support.
- Added AVC/H.264 fallback for eligible HEVC episodes, preserving playback position, audio, subtitles, and episode history.
- Added durable retries for failed Stalker live categories, scoped to the current provider configuration and visible categories, with retry promotion and cleanup committed atomically (Room migration v80 to v81).
- Added SMB2/SMB3 share destinations for DVR recordings, with encrypted device-side credentials and in-app playback and deletion.
- Added live recording controls and HLS capture while watching through a shared connection, including byte-range and fragmented MP4 streams.
- Added Stalker provider setup from supported Stalker playback or export URLs in the URL tab by detecting the portal and MAC address.
- Added global and per-title VOD audio and subtitle preferences to portable backups, while preserving compatibility with earlier backup files.
- Added configurable automatic provider sync in Settings, with global defaults and per-provider overrides for content sections, catalog and guide intervals, network, charging, idle, and preferred run times. It is enabled by default for saved providers, with catalogs refreshed every 24 hours and guides every 6 hours, and shows refresh status and timestamps.
- Added 12 new translations: Albanian, Bulgarian, Croatian, Filipino, Hindi, Macedonian, Malay, Persian, Serbian, Slovak, Thai, and Traditional Chinese (Taiwan), complete across the app and feature modules.

### Fixed

- Fixed "Playback paused by quality limits" stopping channels that have only one quality, or that do not report their quality. A channel above your limit now plays, and a short notice says which limit it exceeds and where that limit was set. This also fixes MultiView tiles and the Compatibility video decoder, which stopped silently above 720p.
- Fixed a "Limit this playback" choice carrying over to the next channel, and two quality settings changed right after each other undoing one another.
- Fixed choosing the Custom quality profile replacing the custom values you had saved.
- Fixed limits saved for a channel or provider sometimes being ignored after opening a channel from its preview.
- Fixed Guide schedules briefly appearing and disappearing during background updates, and missing provider EPG requests for channels loaded after the first page.
- Fixed Jellyfin Quick Connect QR links to use the Web Quick Connect route and safely encode the pairing code.
- Fixed QR provider pairing session cleanup and request validation, including expired sessions, malformed or oversized submissions, slow clients, and duplicate submissions.
- Fixed the VOD playback settings sheet remaining visible over picture-in-picture playback.
- Fixed live channels in custom groups showing **Add** instead of **Remove** in the channel options dialog.
- Fixed successful new-provider setup staying on Add Provider; new providers now navigate to Home, while edits return to the previous screen.
- Fixed repeated stream restarts during network outages and unnecessary recovery from nonfatal audio errors.
- Fixed stalled live playback recovery to refresh the live window without interrupting active network retries.
- Fixed adaptive playback failing to try another available rendition after eligible server or missing-segment errors.
- Fixed expiring stream links renewing only once or unnecessarily restarting unchanged playback.
- Fixed manual video-quality selections resetting during stream renewal.
- Fixed automatic movie and episode fallback overriding saved variants or manual video-quality choices.
- Fixed movie fallback losing playback position or track preferences, and accepting incompatible sources or conflicting codec labels.
- Fixed Xtream catch-up links opening live content instead of the selected archived program.
- Fixed Xtream playlist setup ignoring the requested HLS or MPEG-TS format when playback format is set to Auto.
- Fixed matching AVC/H.264 and HEVC/H.265 movie versions failing to group together.
- Fixed newly imported movie summaries skipping detail loading.
- Fixed provider diagnostics reporting movie catalogs as stale while their background index was queued, retrying, or running, including Stalker providers.
- Fixed Stalker add-provider security and verification dialogs stretching to near full screen; they now size to their content and use a narrower width on compact screens.
- Fixed Xtream series losing some or all of their episodes after another series was opened (#166). Episode ids are now unique per series instead of per provider, and series cached before the fix are re-fetched the next time they are opened.
- Fixed M3U channels sharing a `tvg-id` but using different stream URLs or Acestream hashes from being incorrectly treated as the same channel (#231).
- Fixed background movie refresh crashes when saved provider credentials cannot be decrypted.
- Fixed Series browsing and background hydration continuing from cached catalog data when saved provider credentials cannot be decrypted.
- Fixed cropped video during adaptive resolution changes on affected Android TV emulators.
- Fixed backup imports rejecting internal restore checkpoints and episode conflict previews matching episodes without their parent-series identity.
- Fixed backup export sharing to remove failed temporary files and share only completed exports.
- Fixed Jellyfin scheduled sync repeatedly fetching movie and series catalogs without checking freshness.
- Fixed scheduled Stalker index checks reading Xtream job state and enqueueing redundant index work.

### Changed

- Quality limits: the most specific limit now wins. A limit saved for a channel, movie or series replaces the one for its provider, and that replaces your general limits, also when it is higher. New channel limits apply to the version you are watching, not to its SD, HD and 4K versions together.
- Recordings, MultiView and the guide preview now follow your quality limits, and setting a limit no longer turns off preloading of the next video.
- The Video Quality menu and the provider quality page now show the real values, such as "Limit this channel to 1080 p".
- Redesigned the QR phone setup website with a modern dark theme, violet accents, responsive provider forms, matching success and error screens, and right-to-left layout support.
- Reused the standard provider setup progress dialog for QR-based additions and displayed live setup progress; localized the phone pairing form to the browser language.
- Improved the VOD UI with consistent subtitle, audio, and OpenSubtitles side panels matching playback settings, separate Sources and Settings tabs, immediate access to provider, online, and device subtitles, and clearer remote navigation and track selection.
- Modernized the visual design across Live TV, Movies & Series details and episode lists, search, split-screen setup and controls, and Settings detail pages and selection dialogs. Unified surfaces, spacing, shapes, and theme-aware colors while preserving the blue default, alternate themes, navigation, and feature placement; selection focus now uses a steady outline without scaling.
- Raised M3U admission ceilings to 500,000 entries and 400,000 live channels or movies per provider.
- Reduced duplicate category requests and per-row identity database work during Stalker provider setup, preserving portal verification and stable catalog IDs.
- Added direct Stalker live-row decoding and bounded ingestion with isolated authorization retries; incomplete responses cannot promote a full catalog, and bootstrap prefixes do not certify bulk catalog fidelity.
- Overlapped Stalker live-category and bulk requests when provider admission allows it; category fallback now streams isolated attempts, preserves failed scopes, stops bootstrap after its accepted prefix, and leaves incomplete live coverage eligible for durable refresh.
- Improved Stalker VOD recovery and hydration: an empty first page retries through the paged API without accumulating a whole category, page provenance and durable continuation remain accurate, and category protection is read in the page commit transaction.
- Fenced Stalker index row, checkpoint, metadata, and prune writes by the active provider-workflow lease; preserved mixed movie/native-series/VOD-derived-series classification and page ordering.
- Updated scheduled sync for Xtream, Stalker, M3U, and Jellyfin to refresh stale sections for saved providers through their current sync paths, defer background work during playback or recording, and catch up when the device becomes idle.

- Reworked Xtream Live sync with streamed decoding and bounded staging, and made bulk-first `AUTO` the normal-build default with category fallback for safety conditions and bulk failures.
- Applied the Xtream live strategy to Add Provider and Settings refresh, including hidden-category routing and clearer sync progress.
- Reduced repeated Xtream movie/series summary work with fingerprint checks and bounded resumable indexing; prioritized catalog work before guide refreshes and coalesced duplicate imports.
- Improved playback buffer memory limits based on stream bitrate, device memory, and multiview usage.
- Prioritized active playback over adjacent-item preloading and removed startup thumbnail warmup.
- Improved seek previews with request-header support and cancellation when seeking or leaving the player.
- Reduced audio output buffering for more responsive playback.
- Restored automatic live playback speed adjustments to stay near the live edge.
- Clarified in Settings that backup files contain provider passwords in readable form.
- Updated all missing translations across the app and feature modules.

## [1.0.19]

### Added

- Added exit icon in the top navbar.
- Added a pop up warning when trying to exit a player (Off by default, can be toggled in settings).

### Fixed

- Fixed pressing OK in the live TV player activating the overlay back button and returning to the channel list.
- Fixed live streams continuing to play in the background after leaving the player by returning the preview handoff to the surface it started from.
- Fixed focused icon buttons turning fully white and hiding their icon.

## [1.0.18]

### Added

- Added an optional Live TV clock overlay with configurable corner placement, size, digital/clean/serif fonts, and System, 12-hour, or 24-hour time formatting.
- Added VOD chapter navigation with timeline markers, chapter selection, and previous/next chapter actions.
- Added chapter skip actions for Intro, Opening, Recap, and Outro segments, with contextual labels and seek-to-end behavior.
- Added chapter-aware series autoplay that presents the existing next-episode countdown when end credits begin, while preserving the end-of-video fallback for media without usable credit chapters.
- Added adaptive startup bitrate selection using network-class defaults and recent bandwidth measurements.
- Added selectable Classic blue, M3 purple, and Light app themes, with persistent settings and backup/restore support.
- Added persistent VOD audio and subtitle track choices: selections are saved per movie, shared across all episodes in the same series, and used as a global fallback for other VOD titles when a matching track is available; language and label matching survives provider track-ID changes, and explicit subtitle-off choices are preserved.
- Added an opt-in Live TV setting to auto-hide the category sidebar after selection, with Back-button and focus-aware restoration.
- Added VOD category pinning for Movies and Series, with pin-first browsing, Android TV pin controls, and pinned category content shelves on the Home dashboard.
- Added measured frame-rate and stream-bitrate diagnostics for IPTV playback, including MPEG-TS streams that omit these values from their metadata.
- Added portal-backed Stalker VOD search with mixed movie/series results, persisted result IDs, paging, parental/hidden-category filtering, and a Browsing setting to disable it.
- Added a Media3 `FrameExtractor` pilot for supported VOD seek thumbnails, while retaining `MediaMetadataRetriever` as a fallback for unsupported or failed sources.
- Added bounded VOD and episode sliding-window preloading for current and adjacent series or catch-up items, with lifecycle cleanup, stale-session protection, and direct-playback fallback; ordinary live playback remains on its existing path.
- Added native adaptive M3U playback metadata support for Kodi-style manifest and DRM directives, including DASH, HLS, and Smooth stream selection, per-entry headers, User-Agent and Referer handling, remote Widevine/PlayReady/ClearKey licenses, and static ClearKey keys.
- Added restart-safe persistence for adaptive M3U playback configuration through the Room v77-to-v78 migration, preserving metadata across imports and playback resolution without logging raw key material.

### Fixed

- Fixed provider observation cache eviction when another provider configuration fails to decode, preventing removed providers from retaining stale configuration data if they are added again later.
- Fixed an episode-completion `StackOverflowError` caused by playback history marking recursively invoking itself instead of the watched callback.
- Fixed opening credits and post-credit scenes being treated as end credits, and tightened generic Credits detection to avoid triggering next-episode autoplay too early.
- Fixed VOD “More Like This” movie posters opening movie information instead of starting playback directly.
- Fixed native EPG resolution for large channel lineups by chunking program lookups to stay below SQLite bind-variable limits on older Android devices.
- Fixed EPG collisions for channels sharing an EPG identifier by keying resolved guide data by the provider stream ID when available, while preserving legacy EPG-ID fallback queries.
- Fixed grouped VOD browse pagination and infinite scroll by using cursor windows, deduplicating before offset/limit application, and handling zero-timestamp catalog entries consistently.
- Fixed provider configuration decoding after typed-provider migrations that omitted the embedded configuration type, preserving access to existing provider settings and credentials.
- Fixed Stalker compatibility discovery treating every tokenless HTTP 200 response as a rate limit; generic endpoint or recipe responses now continue through fallback discovery.
- Fixed Stalker VOD playback on portals that reject bare movie commands by resolving movie file rows and trying validated `/media/file_<fileId>.mpg` fallback commands while preserving existing playback behavior.
- Fixed Stalker VOD category layout drift by retargeting stale stored category types before synchronization instead of forcing an unnecessary catalog re-download.
- Fixed Stalker guide synchronization continuing through dead per-channel EPG endpoints after both bulk and first per-channel responses are confirmed empty.
- Fixed Stalker channel logos returned as bare or portal-relative paths by resolving them against the portal logo directory, including channels imported before the fix.
- Fixed Xtream series showing an empty episode list after re-entering: a hydrated series whose local episodes went missing is now re-fetched, and re-hydration no longer replaces a larger cached episode set with a smaller, partially re-scraped provider response.
- Fixed adaptive M3U metadata being dropped between playlist parsing, import staging, catalog synchronization, and channel or movie playback reconstruction.
- Fixed Xtream Codes and Xtream M3U URL setup crashing on devices with a broken hardware-backed Keystore (such as some budget Android TV boxes): credential encryption now falls back to a software key instead of aborting when the device cannot generate a hardware key.
- Fixed a freshly-added EPG source resolving to no matches after assignment by downloading it once on assignment before re-resolving the provider's guide mappings, so the source has programme data available when it is first used.

### Changed

- Redesigned Settings around focused pages: Playback now separates audio, subtitles, network, controls, timers, and compatibility; Browsing is replaced by Live TV, Movies & Series, and App & Remote.
- Added consistent settings cards, readable value rows, a single activation target for switches, proper category icons, and adaptive TV/compact navigation. Back restores the overview position and selected page.
- Organized recording, backup, and support actions into dedicated pages, and moved Xtream text compatibility from Privacy to Providers without changing stored preferences or playback behavior.
- Improved long-running app responsiveness by sharing memoized provider observation streams, reusing redacted configuration projections across collectors, moving snapshot reads and decoding off the main thread, and removing per-screen repository subscriptions from the app shell.
- Updated the AndroidX Media3 playback stack from 1.9.2 to 1.11.0:
  - Improved external subtitle loading and preferred subtitle-language selection, while keeping optional subtitle I/O failures non-fatal to playback.
  - Updated the bundled FFmpeg decoder artifact to the matching Media3 release.
  - Inherited playback reliability fixes for decoder recovery and prewarming, codec reuse and flushing, audio-output retries, low-memory load control, and HLS, DASH, and MPEG-TS seeking and timeline handling.
  - Inherited subtitle timing and parser fixes for TTML and VobSub content.
  - Inherited compatibility improvements for HLS Content Steering, DASH/HLS metadata, AV1 and Dolby Vision, VVC, Matroska, and MP4 formats when supported by the device.
  - Reduced unnecessary artwork metadata extraction during playback to lower memory use on TV devices.
- Improved Android TV navigation, focus handling, and Back-button behavior across Live TV, player controls, provider setup, and Settings.
- Polished TV Guide settings inputs with visible theme-aware field boundaries, readable placeholder and entered text, and predictable keyboard dismissal from touch, mouse, and TV controls.
- Redesigned the VOD playback controls UI, including the control layout, actions, and navigation behavior.
- Improved playback quick-action readability by using shared theme-aware content colors across focused and unfocused controls, keeping contrast consistent across all playback buttons.
- Improved Live TV control reliability, including timeshift seeking and rewind interactions.
- Improved reliability when configuring providers, importing settings, and preserving playback preferences.
- Updated Italian translations across the app and feature modules, including previously missing strings and corrected resource ownership.
- Improved Stalker EPG synchronization by increasing channel batch sizes from 500 to 5,000, reducing request overhead for large channel lineups while retaining bounded processing.
- Reduced storage usage by limiting the shared HTTP cache to 16 MiB and pruning past EPG entries after 12 hours when a provider does not require a longer catch-up window.
- Improved device orientation behavior by allowing portrait rotation on phones and tablets while keeping Android TV and Fire TV interfaces locked to landscape.
- Improved grouped VOD deduplication performance by moving movie and series presentation work off the main thread, adding bounded normalization caches, and avoiding unnecessary ICU normalization for ASCII titles.
- Improved Stalker authentication resilience by stopping repeated handshakes after explicit soft-throttle signals, reusing short-lived encrypted sessions across provider instances and process restarts, and restoring session cookies for resumed API requests.
- Improved Stalker on-demand guide loading by preferring numeric short-EPG lookups, pacing prefetch requests, and publishing guide results in bounded chunks.
- Reduced repeated empty Stalker guide requests by sharing provider-scoped, expiring empty-key cache state between the Guide and Home now-playing fallbacks.
- Improved new Stalker provider onboarding by importing a capped live preview and category shells first, then scheduling a generation-aware background sync for the complete catalog and guide.

## [1.0.17]

### Added

- Added picker-free Android TV local backup export and restore, publishing exports to `Downloads/StreamVault` when available and falling back to app-managed storage when a system document picker is unavailable.
- Added provider credential snapshots to new local backup exports so restored providers can sync without manual password re-entry.
- Added local backup management with confirmation-based deletion for StreamVault-created Downloads, app-private, registered SAF, and supported Fire TV USB exports.
- Added timestamped Google Drive backup bundles containing the exact exported JSON and its matching provider credentials, with newest-first snapshot selection, ten-backup retention, and compatibility with legacy Drive backup formats.
- Added Google Drive snapshot management and deletion in Settings, plus multi-snapshot selection in both Settings and provider onboarding before the normal import preview.
- Added portable provider and catalog identities for favorites and playback history, including series and episode relationships, so restores can resolve records after local database IDs change.
- Added Android TV DPAD-aware scrolling, scroll guidance, initial focus, and footer-to-form focus routing for the backup import preview.
- Added the living backup/restore review and expanded Google Drive setup documentation covering supported flows, compatibility, privacy, and remaining limitations.
- Added generic Stalker/Ministra compatibility discovery across portal endpoints, authentication modes, and device profiles.
- Added Stalker portal transport controls for custom headers, API/player User-Agents, HTTP proxies, request rules, and TLS handling.
- Added Stalker catalog readiness tracking, persisted portal capability state, diagnostics, and playback recovery telemetry.
- Added generic Stalker catalog and playback support across Live TV, VOD, Movies, and Series.
- Added Stalker VOD browsing with paged loading, on-demand catalog expansion, and complete-category loading as an option.
- Added M3U-only VOD classification and manual organization: users can classify imported entries as Movies or Series from Live TV long-press menus, review and group episodes into series with editable names, seasons, and episode numbers, and move items back to Live TV; persisted provider/source overrides survive refreshes and use app-owned destinations without exposing source group names or emojis, while non-M3U providers remain unchanged.
- Added bounded XMLTV ingestion with deterministic timezone-policy handling for large or inconsistent guide feeds.
- Added capability-based provider routing with typed configurations and stable provider identities across supported sources.
- Added checkpointed, idempotent backup restore with semantic ID mapping, partial-result reporting, and bounded import validation.
- Added WorkManager-first recovery for scheduled work, including boot, package replacement, and exact-alarm permission changes.
- Added shared data-sync quota accounting and timeout finalization for recording and download operations.
- Added durable process-death download reconciliation with safe resume and restart handling.
- Added complete historical Room migration coverage through the current database schema.
- Added durable provider workflow checkpoints, configuration revisions, and recovery state for resumable background operations.
- Added plugin provider ownership and playback-routing support for safer plugin integrations.
- Added session-scoped playback coordination and recovery to prevent stale preparation work from changing the active player.
- Added app-update policy and worker support for channel-aware update checks.

### Changed

- Changed local backup naming to include milliseconds and collision handling, and changed successful SAF exports to be tracked as app-managed backups for later cleanup.
- Changed Drive push, pull, listing, and deletion operations to serialize access, classify authorization/network/payload failures, and keep pending credentials tied to the selected backup snapshot.
- Changed backup import/export admission to enforce bounded byte, JSON, and credential limits while removing rejected partial staging files and failed picker-free export targets.
- Changed backup checksum validation to prefer the exact exported JSON bytes while retaining compatibility with legacy parsed-object checksums.
- Changed backup restore conflict detection and replacement scopes to use provider identity, stable content identity, and group names instead of relying only on local Room IDs.
- Improved Stalker bulk live synchronization to tolerate slow large catalogs, detect stalled transfers, retry transient failures, and fall back to category loading when needed.
- Improved Stalker playback resolution with content capability detection and direct-media fallback for portals that return non-standard playback responses.
- Improved provider ingestion with bounded M3U, XMLTV, and Jellyfin processing that preserves the last committed catalog when a refresh fails or exceeds limits.
- Improved provider isolation for Stalker sessions, portal expiry recovery, timezone-aware dates, and collision-resistant remote IDs.
- Improved cancellation and recovery across downloads, reminders, backups, provider synchronization, and Jellyfin catalog pagination.
- Improved recording, timeshift, and plugin IPC resource ownership so cancellation and cleanup cannot outlive their sessions.
- Improved provider-scoped progress and serialized workflow admission so concurrent work cannot overwrite another provider's state.
- Improved plugin discovery with bounded cancellation, stable source identity, and lifecycle reconciliation.
- Improved playback progress persistence with coalesced writes, lifecycle flushes, and targeted Watch Next updates.
- Improved local database maintenance and long-lived caches so offline maintenance works and provider-owned entries are evicted safely.
- Improved XMLTV parsing and EPG-source handling to apply ingestion limits, preserve source policies, and recover cleanly from interrupted refreshes.

### Fixed

- Fixed checksum-mismatch failures in release-built and Google Drive-round-tripped backups by pinning serialized backup DTO fields, accepting earlier obfuscated field aliases, and preserving the original exported JSON text.
- Fixed repeated imports of the same backup after a provider or restored data was deleted by reopening completed restore checkpoints and applying the selected conflict strategy again.
- Fixed portable favorites, groups, and playback-history restoration across changed provider/catalog IDs, including unresolved-reference reporting, provider resynchronization, and safe replacement of affected provider/type scopes.
- Fixed stale Google Drive credentials and snapshot state leaking into normal imports, failed pulls, dismissals, sign-out, and incomplete restores; credentials are now applied only after a complete restore, and sign-out revokes Drive access before clearing the local session.
- Fixed partial restore handling so the selected source and import plan remain available for retry while credentials and completion state are cleared only after a complete restore.
- Fixed Google Drive backup races and mismatched backup/credential generations by bundling the matching snapshots, validating selected file IDs before deletion, and cleaning up legacy credential companions when required.
- Fixed oversized, malformed, and failed backup transfers so they are rejected with classified errors and do not leave partial local, cache, or Drive staging files behind.
- Fixed Android TV backup actions that previously depended on an unavailable document-picker app, and broadened file-manager intent handling for generic JSON MIME types.
- Fixed backup preview focus trapping on Cancel/Import by moving initial focus into the dialog body and routing DPAD Up back to the scrollable form.
- Fixed Stalker VOD loading for very large catalogs by paging within safe limits instead of aborting the catalog.
- Fixed Stalker poster, backdrop, and channel artwork loading when portals return relative image paths.
- Fixed Stalker Series loading for portals that expose series through VOD endpoints, with improved category mapping and fallback behavior.
- Fixed Stalker VOD and Series requests so mixed VOD/Series portal responses are classified correctly.
- Fixed Jellyfin image authentication so account-scoped image URLs use the correct provider credentials.
- Fixed failed provider replacements so the previously active configuration and catalog remain usable until the replacement is committed.
- Fixed reminder delivery failures so they remain observable and retryable instead of being marked as delivered.
- Fixed legacy external-route decoding on API 25–32.
- Fixed failed live-history writes so returning to the same channel can retry persistence.
- Fixed provider deletion and backup restore cleanup by recording durable work and resuming safely after interruption.

## [1.0.16] - 2026-06-19

### Added

- Added separate Audio Decoder Mode and Video Decoder Mode playback settings, so users can control audio and video decoder selection independently while existing combined decoder preferences continue migrating to both controls by default.
- Added a selectable Local Live Rewind backend preference with `Automatic`, `Storage`, and `Memory` modes, so users can control whether live rewind prefers app storage or stays memory-backed when troubleshooting storage-wear or device-compatibility concerns.
- Added provider-level guide-source and channel-logo source policies for supported IPTV providers, including setup and settings controls to prefer supplier data, prefer external XMLTV data, or disable guide usage entirely on a per-provider basis.
- Added a `Show Favorites category` Live TV setting plus a matching Live TV category action, so users can hide the virtual Favorites rail the same way they can already hide All Channels and Recent.
- Added two Live TV-aware startup landing options: `Play first favorite channel`, which launches the current number-one live favorite based on the saved favorites order, and `Play last watched live channel`, with both modes falling back to Live TV when no valid startup channel is available.
- Added capability-aware catch-up playback handling for Xtream and Stalker providers, including archive mechanism detection, replay-window diagnostics, and provider-specific troubleshooting messages.
- Added Google Cast entry points to movie details and series details, including casting the current movie, the resume episode, or an explicitly selected episode with title, artwork, and saved watch progress metadata.
- Added a richer manual provider-sync overlay in Settings with current-section labeling, elapsed-time tracking, and a cancel action for cancelable sync operations.
- Added provider deletion progress bar.

### Fixed

- Fixed bare-hostname URL resolution so Jellyfin, M3U playlist, and EPG source paths now probe for HTTPS and fall back to HTTP the same way Xtream and Stalker already did; previously a bare hostname entered for Jellyfin was silently forced to HTTPS with no fallback, and bare-hostname playlists or EPG sources passed validation but failed at fetch because no scheme was stored.
- Fixed URL scheme detection in bare-hostname resolution so `file://` and `content://` local playlist and EPG URIs are no longer mangled into `http://file://…` by the protocol probe.
- Fixed HTTPS protocol probe to treat any non-redirect response (including 4xx and 5xx) as proof that the TLS endpoint is reachable, and only fall back to HTTP when the server issues a 3xx redirect or the connection fails entirely.
- Fixed bare-hostname validation in playlist and EPG URL fields so schemeless input is accepted consistently across all provider setup flows, matching the behavior already present for Xtream and Stalker.
- Fixed in-app update handling so downloaded APKs are recognized as install-ready, stale downloaded APKs no longer block newer releases, unknown-sources permission prompts preserve the downloaded update for retry, and Home/Settings use the same channel-aware newer-version logic.
- Fixed Xtream raw live MPEG-TS playback using an HLS-specific Media3 TS extractor mode; direct `.ts` live streams now use the standard single-program TS path, improving compatibility with providers whose endless transport streams were failing during startup and retry recovery.
- Fixed external-only guide behavior so providers can now strictly avoid supplier Xtream/Stalker guide fallback, clear stale external-vs-provider mapping behavior correctly when policy changes, and resolve channel logos from supplier or matched EPG icons without overwriting stored supplier logos.
- Fixed Live TV default-category entry so opening Live TV with a saved default category now moves focus into the first channel in that category instead of leaving focus stranded on the sidebar.
- Fixed catch-up UI wiring so archive badges, EPG history, restart/archive actions, and player diagnostics only advertise replay when the channel has enough metadata to build a replay candidate; catch-up startup now tries all generated replay candidates before surfacing a failure.
- Fixed Google Cast request handling across player and VOD flows so HLS, DASH, SmoothStreaming, MPEG-TS, and progressive streams resolve with the correct Cast metadata, live streams always start from the live edge, VOD streams preserve resume position, and unsupported RTSP/RTMP, DRM, or non-rewritten local/header/proxy-only URLs fail with clearer user feedback instead of inconsistent behavior.
- Fixed Settings busy overlays so backup export, backup inspection, and history clearing no longer show a cancel action they cannot actually honor.
- Fixed Settings `Rebuild Index` sync progress so it now uses the same tracked elapsed-time and cancellation path as the other manual provider-sync actions.

## [1.0.15] - 2026-06-13

### Fixed

- Fixed Picture-in-Picture compatibility on Android 7.1 / API 25 devices.
- Fixed live custom-group counts so badges include grouped favorites correctly, no longer show zero for populated groups, and follow the same grouped channel count users see when opening a group.
- Fixed 4K / UHD / HDR live HLS playback stability by allowing live streams to promote to deeper HLS buffer policies when metadata or observed video format indicates high-resolution or high-bitrate playback needs.
- Fixed series episode preview fallback so missing or failed preview images still show the episode label instead of an empty tile.
- Fixed live playback recovery so decoder failures can retry with an alternate stream format after a software-decoder attempt.
- Fixed movie decoder fallback so HEVC playback failures can retry against an AVC/H.264 variant when another version is available.
- Fixed bundled FFmpeg validation and artifact support so MPEG Layer II (`MP2` / `audio/mpeg-L2`) audio remains available for compatible streams.
- Fixed grouped movie duplicate actions so favorites and custom-group dialogs account for all raw versions while play, copy URL, download, and add actions target the selected version.
- Fixed grouped movie detail loading to reuse the already-known variant group from browse navigation instead of re-discovering duplicate versions again on the detail screen.
- Fixed grouped series detail loading to reuse the already-known variant group from browse, search, continue-watching, and dashboard history navigation instead of re-discovering duplicate versions again on the detail screen.
- Fixed movie library multi-word search so FTS4 prefix matching no longer drops results like `No Place to Be Single` for queries such as `no place`.
- Fixed Stalker endpoint handling so authenticated requests stay on the discovered API endpoint instead of retrying the sibling `portal.php` or `server/load.php` path automatically.
- Fixed Stalker request and playback cookies to only send the required `mac`, `stb_lang`, and `timezone` client values, with encoded cookie formatting and no extra device-identity cookies.
- Fixed Stalker device-profile generation so empty Serial Number, Device ID, Device ID2, and Signature fields stay empty instead of being auto-generated.
- Fixed Stalker profile metrics so `uid` uses Device ID2, and removed `video_out` and `signature` from the generated metrics payload.
- Fixed Stalker profile requests to send `prehash=false` literally instead of numeric `0`/`1` values.
- Fixed the default Stalker `get_profile` version string to use the legacy MAG 250 `5.6.10` profile value expected by stricter portals.
- Fixed Stalker and Xtream setup overrides so saved User-Agent, custom headers, and Stalker advanced compatibility settings are respected across login, sync, playback resolution, and VOD/series detail requests.
- Fixed Stalker HTTP proxy playback support so proxy metadata is preserved through resolved streams and also used by Android TV Input playback.
- Fixed Stalker authentication so a handshake token is only accepted after `get_profile` succeeds without an `Authorization failed` portal error, and cached portal auth now stays reused until that specific authorization failure happens.
- Fixed provider onboarding URL handling so bare-host Xtream and Stalker server inputs resolve their protocol before validation and duplicate checks, allowing auto-detected `http://` or `https://` URLs to save correctly.
- Fixed default Stalker player requests to use MAG-style playback defaults, including `Lavf53.32.100` as the player User-Agent plus explicit `Accept`, `Connection`, and `Host` headers.
- Fixed Live TV favorites, recents, and custom-group ordered lists still collapsing SD/HD/FHD channel variants after grouped variants were disabled.
- Fixed Live TV provider feeds that include hash-wrapped pseudo-channel headers such as `#### GENERAL HD/4K ####` so those non-playable rows no longer appear in channel lists or inflate live category and total-channel counts.
- Fixed download speed test

### Added

- Added optional real-time translation subtitles for supported live playback, with subtitle-menu activation, a configurable external translation-service endpoint, and local Whisper service setup documentation.
- Added episode preview artwork in series details, preferring episode thumbnails and falling back to series poster/backdrop artwork when episode art is missing.
- Added customizable Home dashboard shelves so users can hide default rows, enable extra built-in rows, and reorder the Home layout.
- Added customizable top navigation so users can show, hide, and reorder primary tabs while keeping Settings always available and automatically constraining the default landing screen to visible tabs.
- Added a `Live buffer size` playback setting with `Auto`, `Small`, `Medium`, and `Large` modes for tuning live-stream buffering behavior.
- Added a playback setting to prefer live stream format selection with `Auto`, `HLS`, or `MPEG-TS` modes for Xtream live playback.
- Added Movies duplicate handling with smart/grouped presentation, preferred version ranking, detail-page version selection, sticky manual choices, and playback observations for reliability-based movie variant selection.
- Added Series duplicate handling with smart/grouped browse and search presentation, preferred version ranking, detail-page version selection with sticky manual choice, and raw-safe favorites/custom-group actions across grouped variants.
- Added Stalker advanced HTTP header overrides, including support for custom headers and removing default request/playback headers by leaving an override value blank.
- Added Stalker-specific SSL bypass handling for portal requests and player playback so invalid HTTPS certificates no longer block those connections.
- Added Stalker advanced compatibility options for hw_version, separate API/player User-Agent values, Ethernet/WiFi X-User-Agent link type, HTTP proxy support for API and playback, and action-scoped request blocking/parameter overrides.
- Added automatic HTTP/HTTPS protocol detection for Xtream and Stalker provider server URLs when users enter a bare host, while preserving full URLs that already include a scheme.
- Added Jellyfin provider support for direct Movies and Series library sync, playback, and provider setup from the main onboarding flow.
- Added Jellyfin Quick Connect onboarding with on-screen code and QR flow for signing into compatible servers without typing a password on TV.

### Changed

- Changed the app minimum supported Android version to Android 7.1 / API 25.
- Changed live HLS buffering to use content-aware auto scaling instead of one fixed live profile, keeping normal HD channels responsive while automatically using deeper buffers for detected or observed UHD / HDR / high-bitrate streams.
- Changed low-memory playback devices to cap automatic UHD live-HLS buffer promotion at the medium profile instead of always jumping to the largest buffer target.
- Changed the Stalker `Device profile` field label in setup to `MAG Type` while keeping the same underlying saved value and behavior.

## [1.0.14] - 2026-06-06

### Added

- DB migration from 1.0.12

### Fixed

- Login does nothing issue.

## [1.0.13] - 2026-06-06

### Added

- Added offline VOD download management with a Downloads screen, foreground service, grouped episode downloads, pause/resume/restart controls, and local playback for completed files.
- Added external playback mode and chooser handling so users can hand streams off to external player apps more reliably.
- Added a stream format selector to the player so users can switch formats when decoder recovery needs an alternate stream variant.
- Added a default landing screen setting so startup can open Home, Live TV, Movies, Series, Guide, Downloads, Plugins, or Settings instead of always opening Home.
- Added configurable colored remote button support for Android TV remotes, with global defaults plus playback and live-browse overrides for actions such as guide, channel info, favorites, category pinning, and split screen.
- Added QR-based provider pairing so users can scan from a phone on the same LAN, submit provider details locally, and add Xtream, Stalker, or M3U providers directly to the TV.
- Added a transparent live-TV full guide overlay that opens over player playback, reuses the EPG grid, supports category switching and search, and lets you tune channels directly from the overlay.
- Added a playback setting to let Split Screen/Multiview ignore provider max-connection limits when a provider allows multiple streams from the same IP.

### Changed

- Changed VOD downloads to use a single FIFO provider-stream scheduler with fresh provider URL resolution before each capture attempt.
- Fixed player stream-info failures to preserve and surface the underlying error message instead of dropping it.
- Fixed decoder error recovery to retry against alternate stream formats when available.
- Fixed XMLTV parsing for ISO timestamps that include timezone offsets.
- Fixed EPG repository test setup so reactive time-shift lookups are stubbed correctly during build verification.
- Fixed completed local download playback so `content://`/`file://` files do not consume the provider download lease and do not pause active downloads.
- Fixed failed download Resume to clear partial output and restart through the scheduler.
- Fixed provider playback interruptions leaving downloads stuck in `DOWNLOADING` by cancelling the active OkHttp call and resetting the partial row to zero-byte `PAUSED` state.

## [1.0.12] - 2026-05-15

### Added

- Added live-first Stalker sync with background Movies/Series indexing so providers become usable sooner while VOD keeps loading in the background.
- Added advanced Stalker auth and MAG compatibility support, including MAC-only, credential-based, mixed auth, and stricter MAG identity presets.
- Added variant-aware Stalker playback handling for direct URLs, multi-command entries, temp-link portals, and `play/live.php` / `play/movie.php` backends.
- Added persisted Stalker portal learning for auth mode, portal profile, MAG preset, bootstrap recipe, endpoint preference, cookie mode, and last working playback path.
- Added a Stalker replay-fixture matrix and HAR-to-fixture capture script for onboarding new portal families faster.

### Changed

- Changed Stalker bootstrap from a single happy-path flow into recipe-driven session setup with cookies, localization/modules support, portal fingerprinting, and fallback rediscovery.
- Changed Stalker catalog parsing to preserve backend flags, command variants, archive/timeshift hints, and other portal capabilities for later playback decisions.
- Changed Stalker playback resolution to choose backend-specific strategies instead of forcing everything through one `cmd -> create_link` path.
- Changed Stalker sync recovery and manual sync to reuse indexed state, resume partial work, and avoid duplicate or blocking reloads.
- Changed Stalker EPG refresh to update more safely channel-by-channel instead of wiping healthy guide data up front.

### Fixed

- Fixed delete provider dialog, not closing after deletion.
- Fixed many Stalker portals that could browse catalogs but failed at playback because they needed different auth, bootstrap, cookie, endpoint, or temp-link behavior.
- Fixed incorrect handling of ambiguous Stalker account states such as `status=0`, which could previously be treated too aggressively as expired.
- Fixed Stalker temp-link and backend-family failures being reported too generically by surfacing clearer empty-link and session-rejection diagnostics, including HTTP `204` cases.
- Fixed Stalker indexing and hydration reliability on large or unstable portals with persisted cursors, retries, cooldowns, and safer stale-data pruning.
- Fixed Stalker setup and sync edge cases around wildcard categories, stale progress, provider diagnostics, explicit MAG identity overrides, and per-provider EPG counts.
- Fixed Stalker series detail season selection when some portals returned season-shell rows again for per-season requests, which could make multiple seasons show the same pseudo-episode list instead of that season's episodes.
- Fixed the Movies and Series Filter & Sort dialog layout so chip rows wrap cleanly instead of clipping or wasting space in the VOD modal.
- Fixed VOD category browse sort wiring so `Newest` and `Recently Updated` no longer collapse to the same behavior; Movies now separate release-date ordering from provider-added ordering, while Series keeps `Recently Updated` based on `last_modified` and uses release metadata for `Newest` when available across both Xtream and Stalker category views.
- Fixed top navbar unified search so mixed-case queries match live TV, movies, and series results case-insensitively.
- Fixed `TextureView` live preview and fullscreen playback turning solid green by correcting the player-view handoff path and stale frame retention during render-surface reuse.
- Fixed external XMLTV download URLs that return gzip-compressed MyEPG-style files without a `.gz` suffix so they refresh correctly instead of failing with stream reset or parse errors.
- fixed diagnostics window, size and scrolling capabilities.

## [1.0.11] - 2026-05-13

### Added

- Added close app icon, top right corner in settings tab.
- Added audio decoder names to player diagnostics.
- Added FFmpeg artifact verification plus provenance and LGPL docs.
- Hide Unhide individual channels.
- Added advanced playback settings for audio output and compatibility memory.
- Added richer FFmpeg and compatibility diagnostics.
- Added APK companion plugin discovery, activation, and provider integration.
- Added plugin installation from APK URLs and local files, plus auto-detection of compatible installed plugins.
- Added host-rendered plugin settings screens with persisted values, validation, and plugin actions.
- Added native Activity-based plugin configuration for richer plugin UIs.
- Added channel-name marquee on focused EPG rows and in the player info overlay, plus a persistent resolution badge on the overlay while channel info is visible.
- Added a welcome-screen `Set up later` option.
- Added Google Drive backup sync, onboarding import, and credential restore.
- Added Live TV quick-filter management for hidden categories and channels.
- Added opt-in debug onboarding seeding from `local.properties` with docs and template updates.
- Added real-time first-boot library sync progress on the welcome screen.

### Changed

- Refreshed the Plugins screen with denser StreamVault-styled controls and a dedicated icon.
- Expanded plugin API docs for manifests, installation, IPC, configuration, and UI integration.
- Clarified the Google Drive maintainer guide for `drive.appdata` and production rollout.

### Fixed

- Fixed unsupported audio playback by bundling Media3 FFmpeg decoders for `AC-3`, `E-AC-3`, `DTS`, `MP2`, and `TrueHD`.
- Fixed unsupported audio streams not retrying once in software when FFmpeg is available.
- Fixed explicit `TextureView` live playback getting stuck on green or corrupted frames before first video render.
- Fixed movie playback context and recovery so non-live titles no longer inherit stale live-channel state, external subtitle attachment resumes from the current position, and VOD retries preserve playback progress correctly.
- Fixed in-app updates crossing release channels: stable builds now only offer stable releases, beta builds now only offer beta prereleases, and same-version beta updates fall back to publish time to detect newer beta builds.
- Fixed software nav bars overlapping the app on devices like Nexus 5X.
- Fixed touch and mouse activation for TV plugin controls on non-TV devices.
- Fixed `TvClickableSurface` and `TvIconButton` long-press behavior for home-screen actions.
- Fixed missing favorite actions on series detail screens.
- Fixed Xtream series detail pages rendering empty when only metadata-only season payloads were returned.
- Fixed Xtream live sync category requests hanging near the end of large imports.
- Fixed Xtream live category-bulk partial sync dropping staged channels and leaving providers stuck on `Live 0`/inactive after successful live category imports.
- Fixed VOD category ordering to sort by provider-added time.
- Fixed Stalker VOD category filtering drifting when portal responses omitted category metadata.
- Fixed backup export and import to preserve hidden live categories and channels.

---

## [1.0.10] - 2026-05-11

### Added

- Added Import Backup to startup provider setup, so new installs can restore saved providers from a backup instead of entering provider details manually.
- Added Android TV-friendly backup sharing and open-with import fallback for devices with limited file picker support.
- Added optional provider-level HTTP User-Agent and custom header overrides for Xtream and M3U providers.

### Changed
- Entire Xtream sync methodolgy was changed.

### Fixed

- Fixed long category names in Live TV and VOD classic view so focused rows marquee to reveal the full label, with RTL-aware direction for pure RTL names.
- Fixed movie and series fullscreen overlays taking too much screen space; VOD controls are now slimmer and quick actions stay on a single horizontal row instead of wrapping into a large second row.
- Fixed Live TV preview surface mode now matching fullscreen playback.
- Fixed fullscreen live playback now falling back from broken `TextureView` sessions to `SurfaceView`.
- Fixed player A/V sync state wiring in the fullscreen player UI.
- Fixed generic provider requests sometimes being sent without a User-Agent or consistent request identity. Xtream API, M3U playlist, and provider EPG requests now use a shared app-level User-Agent fallback with provider-scoped request profiles and sanitized request-header diagnostics; Stalker keeps its dedicated MAG-style identity path.
- Fixed favorites, recent live, and continue-watching provider scoping in all-providers mode.
- Fixed favorites persistence: partition-safe reorder, atomic move/merge, duplicate-safe global favorites, correct group counts.
- Fixed favorites screen empty-state so recent activity still appears when no favorites are saved.
- Fixed provider onboarding completing with a warning instead of failing when saved providers have a failed initial sync.
- Fixed Xtream and M3U onboarding validation: rejects embedded credentials, safe playlist-to-Xtream conversion, shared password validation.
- Fixed Xtream Live TV categories showing zero items when providers only send category membership in `category_ids`.
- Hardened playback session lifecycle for main, preview, and multiview engines; fixed stream renewal/catch-up/rewind losing headers, stale quality selections, and needless full re-prepares on metadata-only route updates.
- Fixed live playback decoder startup crashes and Auto-mode stutter by preferring hardware first with one software fallback.
- Fixed Fire OS / Android 9 playback-start crashes caused by unsupported SQLite UPSERT syntax in playback compatibility history persistence.
- Fixed default `AUTO` playback startup to use a safer stock Media3 path unless users explicitly enable AV sync or select a non-default decoder mode.
- Fixed automatic playback recovery to stay bounded and progressive instead of looping through aggressive startup-time workarounds.
- Fixed compatibility history so it is advisory only, non-fatal, and ignored during clean first startup.
- Fixed fatal playback failures now generating a release-safe crash report that users can view, share, and delete from Settings.
- Fixed several DVR lifecycle edge cases around recording promotion, foreground-service startup, handoff, and recovery.
- Fixed recording schedule backup/restore for padding, recurring rules, and partial import failures.
- Fixed reminder and recording scheduling: exact-alarm enforcement, stale suppression, alarm identity/cleanup, OS alarm cancel on provider delete.
- Fixed Android 13+ reminder and recording alert delivery by adding notification permission handling.
- Fixed backup import applying preferences before Room restore completed.
- Fixed movie and series filtered browse views returning drifted totals or broken paging.
- Fixed persistence guardrails: single active provider, cross-provider favorite group assignments rejected.
- Fixed Android TV app-shell re-entry for launcher and external navigation; rejected unsupported route payloads.
- Fixed Watch Next, launcher recommendations, and Live Channels staying aligned during provider switches and deletes.
- Fixed TV continue-watching and guide resilience: episode resume context preserved, Live Channels holds last-known-good rows during EPG gaps.
- Fixed search oversampling to 500 candidates before reranking so alphabetical SQL order no longer drops better matches.
- Fixed partial search failures showing as full empty state; sections now fail independently with a distinct "Search unavailable" notice.
- Fixed dashboard combined-profile VOD/health sourcing from a non-member provider.
- Fixed continue-watching in combined-profile mode now spanning all member providers.
- Fixed continue-watching and recommendations degrading silently to empty on transient IO failures; explicit degraded state shown instead.
- Fixed TV launcher recommendation channels being deleted on transient failures; channels preserved until a successful refresh confirms empty.
- Fixed TV launcher recommendations in combined-profile mode sourcing from a validated member, not the globally active provider.
- Fixed switching to a combined live profile not triggering a launcher recommendation refresh.
- Fixed provider delete requiring no confirmation; now requires explicit confirmation, is blocked while in-flight, and reports success/failure.
- Fixed active-provider switch writing preferences before the repository call succeeded.
- Fixed combined M3U profiles allowing activation with no enabled members and removal/disabling of the last enabled member while active.
- Fixed settings forms (combined M3U, EPG source add) dismissing before async operations complete; forms stay open with input intact on failure.
- Fixed backup import dialog allowing double-confirm in-flight and confirmation with all sections disabled; guard is now an atomic state transition.
- Fixed EPG source refresh only updating providers visible in the current settings session.
- Fixed EPG assignment observer jobs accumulating for deleted providers; cleaned up immediately on provider removal.
- Fixed recording storage settings (folder, pattern, retention, concurrency) racing on concurrent updates; writes serialized behind a mutex.
- Fixed privacy toggle rows firing twice from outer surface and inner Switch; Switch is now a passive indicator.
- Fixed internet speed test card allowing concurrent test runs.

---

## [1.0.9] - 2026-04-27

### Added

#### Player
- A/V sync offset controls — global and per-channel overrides; accessible from the channel info overlay (live) and player controls overlay (VOD).
- Compatibility Mode — improved decoder/surface fallback for stalled video playback.
- Video Surface selection — choose Auto, SurfaceView, or TextureView in Playback settings for device-specific rendering issues.
- Time format preference (System default, 12-hour, 24-hour) in Settings.
- Sleep timers — Stop Playback After and Allow Standby After Idle, with presets, countdowns, and warning overlays; defaults saved in Playback settings.
- Auto-Play Next Episode for series — 10-second **Up Next** countdown with Play Now and Cancel; toggle in Playback settings (on by default).

#### VOD
- Infinite scroll preference for Movies and Series — auto-load more rows and posters while browsing, or keep a manual Load More button.

### Fixed

- Fixed excessive live TV buffering from 1.0.8 — minimum buffer threshold reduced to 8 seconds (was effectively 30 seconds).
- Fixed inconsistent AM/PM and 24-hour timestamps — selected time format now applied consistently across Guide, Player overlays, Home, History, Dashboard, and Settings.
- Fixed EPG guide cutting off at 60 channels per category — additional channels now load automatically on scroll.
- Fixed a crash when opening Settings → EPG Sources on some devices by making the EPG source and provider list item keys unique.
- Fixed background EPG sync from stalling Live TV category loading after provider add.
- Fixed Stalker live sync loading large `get_all_channels` catalogs in a streaming, batched path to avoid out-of-memory crashes.
- Fixed Stalker live sync when portal category requests fail — the app now stages bulk live channels first and recovers fallback categories instead of leaving Live TV empty.
- Fixed Stalker native EPG fallback on portals that ignore per-channel `ch_id` requests and keep returning the full bulk guide — sync now detects the broken response shape and stops repeating the large download loop.
- Fixed modern VOD/series shelves to load on demand in smaller visible batches, with paged Stalker category loading and throttled Xtream category previews.
- Fixed Stalker series details using local numeric IDs instead of provider-native series IDs, which broke series info loading on portals that use composite IDs.
- Fixed Stalker series titles being overwritten by season-shell or numeric fallback names when detail payloads omitted the real title.
- Fixed shell-only Stalker series seasons to follow up with derived `season_id` requests and use explicit episode commands when the portal provides them.
- Fixed shell-based Stalker episode playback on stricter portals by passing the episode number into `create_link` instead of always using `series=0`.

---
## [1.0.8] - 2026-04-22

### Added

- Added resume action on movie and series detail screens — shows formatted position and episode context (e.g. "Resume · S2 E3 · 23:45").

### Fixed

- Fixed Pro-mode Live TV preview to fullscreen handoff so live playback can continue more smoothly without media-session crashes.
- Fixed manual EPG add flow crashing instead of showing a proper error.
- Fixed M3U/M3U8 playlists using `#EXTGRP` loading all Live TV channels into one group.
- Fixed Stalker live sync over-requesting channels on provider add.
- Fixed Stalker EPG sync making redundant requests for duplicate or placeholder guide keys.
- Fixed Stalker background EPG sync skipping the bulk portal request and going straight to per-channel fetches.
- Fixed new Stalker providers defaulting to upfront EPG sync instead of background sync.
- Fixed Stalker playback on portals requiring MAG-style headers or fresh direct-URL resolution.
- Fixed Stalker probe failures and HTTP `456` errors being reported too generically.
- Fixed Xtream fast sync leaving movie and series categories temporarily empty.
- Fixed VOD browse pagination skipping items or leaving groups incomplete.
- Fixed VOD resume position, episode progress, and continue-watching state not updating reliably.
- Fixed silent audio when a stream's codec (e.g. EAC3, AC3) is unsupported — player now surfaces a clear error.
- Fixed Xtream Live TV taking a very long time to load on first sync with large providers (50k+ channels).

---

## [1.0.7] - 2026-04-20

### Added

- Added Stalker Portal provider support.

### Fixed

- Fixed startup crashes on some Android 9 devices when secure preference storage fails to initialize.
- Fixed Picture-in-Picture setup on devices that report invalid or unsupported video aspect ratios.
- Fixed launch crashes for some upgrades from 1.0.4 or earlier caused by orphaned provider content left behind by older deletes.
- Fixed first-frame video freezes on some devices in fullscreen, live preview, and multiview playback.
- Fixed some playback failures not retrying after video had already started.

---

## [1.0.6] - 2026-04-19

### Fixed

- Fixed crash on upgrade from 1.0.4 to 1.0.5. The database migration FK integrity check (`PRAGMA foreign_key_check`) was running against the entire database instead of only the tables each migration modified. Users with any pre-existing orphaned rows (deleted provider history, stale EPG mappings, etc.) would hit an `IllegalStateException` and the app would crash on launch. Fresh installs were unaffected. The check is now scoped to the specific tables each migration writes to.

---

## [1.0.5] - 2026-04-16

### Added

#### Live Playback & DVR
- Added live rewind (timeshift) for live channels — up to 30 minutes buffer.
- Added timeline scrubber with live-edge indicator and seek controls.
- Added recording, catch-up, and restart controls directly in the player overlay.
- Added DASH stream support to the rewind engine.

#### Performance & Browsing
- Added incremental channel loading for large providers.
- Added incremental search results with automatic loading on scroll.
- Added automatic paging when reaching the end of the channel list.
- Added HTTP conditional requests (`ETag` / `If-Modified-Since`) to EPG refresh — unchanged feeds return `304 Not Modified` and skip download and parse entirely.
- Added EPG channel icon fallback — channels without a provider logo now use the icon from their matched EPG source.

#### System & Settings
- Added timeshift storage manager with automatic cleanup.
- Added auto-return on failed channels toggle.
- Added automatic update download option.
- Added options to show/hide “All Channels” and “Recent Channels”.
- Added "Hidden" option to Live TV Channel Numbering — hides channel numbers everywhere in the app (channel lists, player overlay, EPG, zap banner).
- Added live channel grouping settings with grouped/raw modes, grouped label style, and variant preference options.
- Added live channel variant selection in the player overlay, separate from adaptive stream quality selection.
#### Recording
- Schedule recordings directly from the EPG guide — Record, Record Daily, and Record Weekly buttons on any future program.
- Configurable pre/post recording padding (start early / end late) — applied automatically to all scheduled recordings.
- WiFi-only recording restriction — optionally prevent recordings from starting on mobile data.
- HLS recording quality cap — respects the per-network video quality preference instead of always picking the highest bandwidth variant.
- Recording conflict resolution dialog — shows which recordings overlap and offers to replace them instead of just showing an error.
- Recording status indicators on channel cards — REC and Scheduled badges on Dashboard and Search screens.
- Skip single occurrence of a recurring recording without cancelling the series.
- Search and filter in the recordings browser by title, channel, or status.
- Stalled-capture watchdog — recordings that stop receiving data for 60 seconds are automatically aborted.
- Automatic retry with exponential backoff on transient network failures during capture.
- Low disk space pre-flight check — scheduled recordings fail early with a clear message instead of writing partial files.
- Push notification on recording failure with channel name and reason.
- Completed recordings open in the player with resume position tracking.
#### VOD
- "Filter & Sort" button now shows active selections as a subtitle (e.g. "Favorites · Rating") and highlights with brand colour when non-default settings are applied — applies to both Movies and Series, modern and classic views.

#### Search
- Long-pressing a channel, movie, or series in Search now opens a context menu with Add/Remove Favorites, Hide, and Parental Lock/Unlock actions — consistent with the same actions available in other screens.

#### Parental Controls
- Added **PRIVATE** protection level — adult categories appear in the sidebar with a PIN lock, but are excluded from Search, EPG Guide, All Channels, and Recent so individual channel names (e.g. explicit titles) are never shown in mixed lists.
- PRIVATE is now the default protection level for new installs.
- Existing users with the old HIDDEN level are automatically migrated to the new HIDDEN (level 3); users previously on LOCKED remain on LOCKED.
- Protection level selection dialog upgraded to a title + description card layout matching other mode-selection dialogs.
- LOCKED level now correctly shows adult content in all views (EPG, Search, All Channels, Recent) — it previously blocked adult content from the EPG guide despite that not being the intended behaviour.

#### Database & Sync
- Search now indexes title, cast, director, and genre with BM25 relevance ranking — results are ordered by match quality.
- Program reminders — tap any guide entry to be notified before a show starts without scheduling a full recording.
- Watch progress and favorites are unified across providers for the same TMDB title — resume a movie on any provider from where you left off.
- Provider catalogs now enforce per-provider row limits to prevent malformed feeds from consuming device storage.
- EPG channel match quality is tracked per channel; channels with weak or missing EPG assignments surface in provider settings.
- Database diagnostics in Settings showing storage usage, per-table row counts, fragmentation level, and maintenance history.
- Background catalog and EPG sync jobs now survive process death and retry automatically on network recovery.
- Search history is now per content-type, timestamped, and stored in the database.
---

### Improved
- Faster loading and lower memory usage for large channel lists.
- More stable playback when switching channels.
- Live channel grouping now keeps raw provider rows intact and builds logical channels with explicit variants at read time.
- Live variant quality parsing now recognizes more tags, including `2K`, `576p`, `540p`, `fullhd`, `ultra hd`, and `uhd`.
- Live variant preference modes now support tag-first ranking and an observed-only mode based on actual playback telemetry.
- Channel grouping sub-options in Settings are visually nested under the main grouping control for clarity.
- Numeric channel entry now accepts up to 6 digits before resetting, which supports larger provider lineups.
- Better handling of live stream buffering and recovery.
- Improved recording settings layout with cleaner action grouping and a dedicated recordings browser dialog.
- Improved update UI feedback during downloads.
- EPG source delete now requires confirmation to prevent accidental removal.
- Refreshing an EPG source shows a per-source loading indicator instead of a global spinner, so multiple sources can refresh independently.
- Settings screen content scrolls up correctly when the keyboard opens, keeping text fields visible while typing.
- EPG feeds with non-UTF-8 encodings (ISO-8859-1/2, Windows-1252, etc.) now parse correctly — channel names and programme titles no longer appear garbled.
- EPG download read timeout increased from 30 s to 120 s for large or slow feeds.
- Catalog sync for large providers is significantly faster — field changes are diffed in Kotlin and applied in a single batched update instead of per-column correlated subqueries.
- EPG program data is now retained for the full catch-up window of each channel (up to 7 days) instead of a fixed 24-hour cutoff.
- EPG staging writes for large feeds are committed in a single transaction, cutting write time for 50 000-program feeds by roughly 10×.
- Series sync now skips unchanged series using server-provided last-modified timestamps, reducing API traffic on repeat refreshes.
- EPG and Xtream API responses are cached using server Cache-Control and ETag headers, eliminating redundant downloads on unchanged feeds.
- Channel and VOD browse lists now use keyset pagination — no items are skipped or duplicated during concurrent syncs and deep pages load faster.
- Movie and series watch-count sort no longer runs a subquery per row — watch count is stored on the content record.
- Playback progress is batched and flushed on a 30-second interval instead of writing to the database on every player tick.
- Partial sync no longer resets the provider refresh timer — only a complete successful sync marks a provider as up to date.

---

### Fixed

#### Playback
- Fixed incorrect channel info after auto-revert.
- Fixed repeated auto-revert causing channel switching loops.
- Fixed last-channel behavior after fallback.
- Fixed RTSP stream playback handling.
- Fixed MPEG-TS playback issues (black screen / corrupt frames).
- Fixed live buffer seeking returning incorrectly.
- Fixed player crashes on some devices.

#### Streaming & Stability
- Fixed stream detection for Xtream channels.
- Fixed DRM handling causing repeated retries.
- Fixed expired stream URLs during playback.
- Fixed heavy live-channel grouping work running too close to UI input paths by moving repository presentation transforms off the main thread.
- Fixed Xtream live recordings failing when provider direct-source URLs expired mid-recording.
- Fixed behind-live-window recovery issues.
- Fixed playback restarting due to EPG updates.

#### UI & Behavior
- Fixed update status stuck on “Downloading”.
- Fixed numeric channel input issues (0 handling).
- Fixed Picture-in-Picture activating incorrectly.
- Fixed missing channel handling after playlist refresh.
- Fixed active recording failures disappearing silently from the player without a notice.
- Fixed garbled average-speed placeholder text in recording details.
- Fixed favorites and custom groups being shared across unrelated providers. Combined M3U sources now merge member-provider favorites and groups in Home and Guide while saving changes back to the original provider.
- Fixed EPG category fallback logic.

#### EPG & Guide
- Fixed `.gz` EPG feeds being double-decompressed and failing to parse.
- Fixed blank URL accepted past the scheme validator when adding an EPG source.
- Fixed EPG list always appearing empty after a fresh install (list was never populated into the UI state).
- Fixed EPG sync rejecting plain HTTP URLs — M3U playlist header EPG (`x-tvg-url`), manual EPG sources, and M3U provider EPG fields now accept HTTP and HTTPS, matching the same policy already applied to Xtream providers.
- Fixed EPG search not escaping `%` and `_` wildcards, returning too many results on certain queries.
- Fixed "now & next" picking the wrong next program when programs had gaps.
- Fixed EPG channel-matching trimming whitespace inconsistently between ID index build and lookup.
- Fixed EPG source refresh not recording errors on failure, leaving stale "refreshing" status.
- Fixed EPG source refresh replacing live data non-atomically — writes now go to a staging area and swap in a single transaction.
- Fixed EPG override-candidates query loading all channels into memory instead of filtering in SQL.
- Fixed `MAX_EPG_SIZE_BYTES` duplicated across two repositories — now defined once in shared config.
- Fixed EPG source refresh not being rate-limited, allowing rapid repeated fetches.
- Fixed `jumpToDay` and `jumpToPrimeTime` using UTC epoch modulo instead of local-timezone arithmetic.
- Fixed guide timeline and program times using hardcoded 24-hour format instead of respecting the device locale.
- Fixed program progress bar gated on `isNowPlaying` flag instead of computing from timestamps.
- Fixed `EpgUiState` using `System.currentTimeMillis()` in default field values, causing inconsistent anchor times.
- Fixed guide search query not debounced, firing a database query on every keystroke.
- Fixed `nowTicker` flow restarting a new timer per collector instead of sharing a single upstream.

#### VOD
- Fixed "New to Old" sort not working for Movies. The `added` timestamp is now correctly used across the full pipeline, matching how series sorting works.

#### Provider Sync
- Fixed sync failing with "Login succeeded, but the initial sync failed" for live-only providers with no VOD or series content.
- Fixed providers with fast sync enabled showing **Partial** status incorrectly — providers now show **Active** when fast sync completes as intended.
- Fixed VOD-only providers (no live TV) failing on first sync when the server returns an empty live-streams response.

#### Database & Cache
- Fixed watch status not updating correctly after history was cleared — unwatched state is now read from the authoritative history table.
- Fixed stale data left behind when a provider was deleted while a sync was in progress.
- Fixed a background EPG job leaking a phantom reference when the job completed before it was registered.
- Fixed "now playing" showing an ended program on long-lived guide screens — current time is refreshed on each display tick.
- Fixed a forward clock jump suppressing cache refreshes beyond the corrected window.
- Fixed FTS search queries with unbalanced quotes or SQLite reserved operators causing crashes — malformed input is now sanitized before reaching the database.
- Fixed EPG provider mutex entries not being removed on provider deletion, leaking memory over long sessions.
- Fixed VACUUM maintenance running concurrently with an active sync, causing spurious sync failures.
- Fixed VACUUM pre-flight silently truncating the WAL file — replaced with a non-destructive passive checkpoint.
- Fixed favorites reordering issuing one database write per item — reordering now uses a single bulk update.
- Fixed category protection not being cleared when category IDs were remapped during a provider catalog restructure.
- Fixed sync session ID collisions after a clock correction — sessions now use random identifiers.
- Fixed database migrations that rebuild tables not verifying foreign key integrity before completing.
---

### Notes
- Live rewind works without provider catch-up support.
- Large playlists now load progressively instead of all at once.

## [1.0.4] - 2026-04-11

### Improved

#### Playback & Streaming
- Improved VOD playback compatibility with provider-resolved streams.
- Improved handling of expired Xtream stream URLs with automatic retry.
- Improved live-stream retry behavior and recovery.

#### TV Guide & Browsing
- Favorites and custom groups now appear in the TV Guide.
- Guide can now start on a selected default category.
- Improved category fallback when channels are missing.
- Improved browsing experience for Movies and Series categories.

#### Settings & UX
- Split Settings into separate Playback and Browsing sections.
- Improved provider sync with faster quick-sync and clearer progress feedback.
- Added Base64 compatibility toggle for Xtream providers.
- Improved About screen with build verification.

---

### Fixed

#### Playback
- Fixed playback failures for expired or invalid stream URLs.
- Fixed RTSP/RTMP casting failing silently.
- Fixed player startup crashes in some cases.
- Fixed audio-only streams not starting correctly.
- Fixed seek-preview thumbnails not clearing properly.

#### EPG & Guide
- Fixed EPG refresh stability and fallback behavior.
- Fixed EPG updates causing unnecessary UI refreshes.
- Fixed stale EPG data overwriting active channels.

#### DVR & Scheduling
- Fixed recurring recording conflicts and scheduling issues.
- Fixed DST-related recording time drift.
- Fixed invalid recordings being scheduled from outdated guide data.

#### Providers & Data
- Fixed Xtream playlist detection and import handling.
- Fixed M3U catch-up and replay support.
- Fixed provider sync inefficiencies and repeated loading.
- Fixed provider deletion cleanup and background sync issues.

#### Updates & Security
- Fixed update downloads getting stuck.
- Enforced HTTPS for update downloads.
- Improved APK integrity verification before install.
- Fixed URL validation edge cases.

#### UI & Behavior
- Fixed navigation focus issues in TV UI.
- Fixed numeric channel input handling.
- Fixed empty-state handling for offline libraries.
- Fixed long-press dialog accidental actions.

#### Performance & Stability
- Reduced memory usage during large operations (EPG, backups, search).
- Improved database maintenance behavior to avoid blocking operations.
- Reduced unnecessary UI recompositions and background work.

## [1.0.3] - 2026-04-09

### Added

#### DVR & Recording
- Added full DVR support with scheduled and background recording.
- Added conflict detection, persistence, and recovery handling.
- Added in-player recording controls and live recording indicator.

#### Providers
- Added combined M3U live sources with merged-provider profiles.
- Added provider management and active source selection in Settings.
- Added optional in-app provider/source browser for Live TV.

#### Localization
- Added broader locale support with improved typography handling.

---

### Improved
- Improved recording and provider settings UI for better TV navigation.
- Improved playback of recordings (now treated as local media).
- Improved storage handling with safe default folders and optional custom locations.

---

### Fixed
- Fixed recording failures/crashes on newer Android versions.
- Fixed D-pad navigation and click issues in recording settings.
- Fixed focus and styling issues in combined-provider dialogs.
- Fixed incorrect or broken translations across some locales.

## [1.0.2] - 2026-04-08

### Added

#### Updates & Settings
- Added in-app update support with download and install.
- Added playback troubleshooting controls (Media Session, decoder preference, timeouts).

#### Providers & M3U
- Added bulk category controls (Hide All / Unhide All).
- Added per-provider M3U VOD classification with refresh support.

---

### Improved
- Improved M3U EPG detection with broader header support and better parsing.
- Improved XMLTV and M3U ingestion to handle malformed feeds more reliably.
- Improved provider setup flows with clearer separation between M3U and Xtream options.
- Improved playback timeout settings with simpler controls.
- Improved player initialization and decoder fallback behavior.

---

### Fixed
- Fixed M3U imports missing EPG URLs due to BOM issues.
- Fixed provider sync to skip hidden categories and reduce overhead.
- Fixed category visibility controls not preserving existing hidden states.
- Fixed M3U sync inconsistencies across refreshes.
- Fixed XMLTV parsing errors on some real-world feeds.

## [1.0.1] - 2026-04-08

### Added

#### EPG Management
- Added manual EPG matching directly from the guide.
- Added EPG source priority controls in Settings.

---

### Improved
- Improved EPG resolution across playback, guide, and Home.
- Improved EPG refresh and assignment to update immediately after changes.
- Improved XMLTV support including gzip-compressed feeds.

---

### Fixed
- Fixed M3U imports not consistently carrying EPG sources.
- Fixed manual EPG overrides not persisting correctly.
- Fixed guide and playback ignoring resolved EPG mappings in some cases.
