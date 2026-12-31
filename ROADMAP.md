# Roadmap

## Proposed home layout

Keep the dock accessible while content scrolls. Hide empty rows and keep detailed browsing in ThirksIPTV.

| Section | Starter scope |
| --- | --- |
| Featured carousel | Cinematic artwork, synopsis, rating when available and title details |
| Streaming services | Netflix, Disney+, Apple TV+, HBO Max and Paramount+ Hub shortcuts |
| Continue Watching | Progress bars and direct resume through ThirksIPTV |
| New & Trending | Two horizontal poster rows |
| Sports Today | Today in local time, upcoming start times and live indicators without scores |
| App dock | Translucent strip for ThirksIPTV and manually selected apps |

Launcher 0.1.9 adds Continue Watching and Sports Today with ThirksIPTV 0.24.49. Check remote focus, resume position, local midnight rollover and sharing revocation on the Cube. Ratings remain planned. VPN status is out of scope.

## Phase 1 · Research and owner review

Deliver the four Markdown documents and commit documentation only. The proposed starting decisions are an independent project, native Views, Glass Dock, accessibility-based physical Home fallback and an eligible custom key for the fast path.

The owner approved implementation of an independent launcher and accepted a modest Home-button delay. Treat experiments with persistent ADB, privileged helpers or expanded accessibility capabilities as separate opt-in decisions.

## Phase 2 · Target-device baseline and redirect proof

After approval, record the Cube model, Fire OS build, display mode, remote model, installed upstream versions and current accessibility setup. Establish stock Home and Home on Fire baselines, including the owner's mapped button. Test only one redirect service at a time and restore prior settings after each comparison.

Qualify exposed custom keys and Amazon window events. Measure OEM broadcast availability, duplicate events, rejected launches and overlay feasibility on the actual firmware. Prove explicit Amazon Home escape and independent Settings recovery before enabling automatic redirection. Hold any Instant Home comparison pending separate approval of its ADB and input-handling requirements.

Measure at least 30 presses per primary warm path under representative conditions. Use high-frame-rate video capturing a visible physical press reference and the screen, then correlate local monotonic timestamps for signal receipt, launch request, resume, first frame and usable D-pad focus. Record first cover frame separately. Include p50, p95, misses, duplicates, stock Home flashes and failures to escape. Start with p95 under 500 ms from press to usable launcher for the eligible warm path as a proposed acceptance target. Report physical Home separately on firmware that enforces the app-switch hold. Record cold starts after process death and screen-off or reboot recovery separately.

## Phase 3 · Offline launcher

Implement native Views and Glass Dock with discovery, icon caching, folders, hide/reorder, local wallpaper and clock/date. Validate 1080p and 4K output with readable type, stable focus, remote-only setup and package changes while the launcher is paused. Add Fire TV Settings and HDMI entries after supported routes are verified.

Measure process PSS and graphics memory on launcher idle, while a separate app is playing, and with any cover allocated. Compare activity launch with an existing task, a resident process without the activity and a cold process. Keep package queries, wallpaper decoding and integrations off the first-frame path.

## Phase 4 · Recovery and release readiness

Test physical Home and custom shortcuts from streaming playback, Settings and Amazon Home. Exercise long Home, rapid presses, repeat keys, Amazon escape, background process eviction, service revocation, force-stop, restart, power loss, standby and HDMI-CEC return. Verify that process failures release control and pending retries never pull the user away from another app. Cover different firmware builds where devices are available and recheck after Amazon updates.

Verify disable, undo and uninstall from stock Settings, preserving pre-existing accessibility settings and normal Amazon Home, remote and update behavior. Document only confirmed firmware features and known failures. Review privacy, dependency notices and setup permissions before any distribution.

## Later · Optional provider integrations

Specify and review the local versioned contract in [RESEARCH.md](RESEARCH.md) before implementing providers. Prioritise the transparent app dock and a compact selection of cached titles. Leave extended browsing in ThirksIPTV. Exclude VPN status and live scores. Any future sports cards should cover today’s events only. Keep each provider optional and the launcher usable without ThirksIPTV or any network service.

### ThirksIPTV Discovery shelf

The shelf now combines cached New, Trending and Popular Hub titles with local artwork. Standalone Movies and Cube acceptance remain open.

Add an optional shelf above the dock with up to twelve cards per service and category. Start with **Movies**, **New on Streaming Hub**, and **Trending on Streaming Hub**. Use ThirksIPTV's existing ordering, filters and active profile rules. Use the Hub's cached chart where available for trending service rows. A title may be browsable in a service without a playable source in the current profile. Open its details or Hub listing in ThirksIPTV and let that app decide which actions are available.

1. **Reuse catalogue results.** Map the Movies and eligible trending rows produced from the ThirksIPTV catalogue and `Ratings.cachedTrending`. Map new Hub releases from `HubStore` snapshots and `HubCatalogue` rows. Keep Hub charts distinct from general trending movies. ThirksIPTV's derived `HomeCache` is process-local, so publish a small persisted snapshot on the ThirksIPTV side when eligible rows or profile visibility change. Populate it from successful cache reads or refreshes that ThirksIPTV already performs.
2. **Expose a read-only contract.** Share the opt-in snapshot through a versioned local provider restricted to an authorized launcher identity. Agree on the release signing and permission model before implementing. Include stable item IDs, row type, display title, service badge where applicable, rank/order, generation and expiry timestamps, optional cached artwork, and a validated app-specific route. Keep API keys, playback credentials, URLs carrying secrets and private database paths inside ThirksIPTV. Use scoped local artwork access or a placeholder when artwork is unavailable.
3. **Keep Home fast.** Render the dock and restore focus first. Read one bounded snapshot off the main thread when the launcher opens or resumes. The launcher does not fetch metadata, start a Hub refresh or rebuild the ThirksIPTV catalogue. Keep the dock usable with missing, incompatible or expired snapshots, and remove the shelf when sharing is disabled or the active profile changes.
4. **Verify on the Cube.** Check that New and Trending match the corresponding IPTV Hub views, that profile changes and disabled services remove their cards, and that cached cards work offline after both apps restart. Verify that D-pad focus stays stable during a refresh and that opening a card and pressing Back preserve the selected card. Compare warm dock usability with the shelf enabled and disabled.
