package com.mesflit.lyra.engine

import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONObject

/**
 * Generates idempotent, fault-isolated JavaScript & CSS payloads injected into m.youtube.com
 * and music.youtube.com. Provides Layer 2 (InnerTube JSON ad pruner + active video ad failsafe),
 * Layer 3 (cookie consent & upsell auto-dismisser + cosmetic CSS), Page Visibility spoofing,
 * SponsorBlock skipping, Return YouTube Dislike injection, Audio-Only mode, speed/loop control,
 * and native MediaSession metadata bridging.
 */
object ScriptInjector {

    fun buildConfigJson(prefs: PrefsStore, isMusic: Boolean, isDarkTheme: Boolean): String {
        return JSONObject().apply {
            put("adBlock", prefs.adBlockEnabled)
            put("cookieBlock", prefs.cookieConsentBlockEnabled)
            put("bgPlay", prefs.backgroundPlayEnabled)
            put("sponsorBlock", prefs.sponsorBlockEnabled)
            put("ryd", prefs.returnDislikeEnabled)
            put("hideShorts", prefs.hideShortsEnabled)
            put("redirectShorts", prefs.redirectShortsToWatch)
            put("hideComments", prefs.hideCommentsEnabled)
            put("hideEndCards", prefs.hideEndCardsEnabled)
            put("audioOnly", prefs.audioOnlyEnabled)
            put("loop", prefs.loopPlaybackEnabled)
            put("speed", prefs.defaultPlaybackSpeed.toDouble())
            put("amoled", isDarkTheme && prefs.amoledWebCssEnabled)
            put("isMusic", isMusic)
            put("musicResponsive", isMusic && prefs.musicDesktopLayout)
        }.toString()
    }

    fun buildUpdateConfigCall(prefs: PrefsStore, isMusic: Boolean, isDarkTheme: Boolean): String {
        val cfg = buildConfigJson(prefs, isMusic, isDarkTheme)
        return "if(window.__lyraUpdateConfig){window.__lyraUpdateConfig($cfg);}"
    }

    fun buildBootstrapScript(prefs: PrefsStore, isMusic: Boolean, isDarkTheme: Boolean): String {
        val cfg = buildConfigJson(prefs, isMusic, isDarkTheme)
        return """
(function(){
  'use strict';
  try {
    var host = (location && location.hostname || '').toLowerCase();
    if (!host || (host !== 'youtube.com' && !host.endsWith('.youtube.com'))) return;

    window.__lyraCfg = $cfg;

    function buildCss(c) {
      var rules = [];
      if (c.adBlock) {
        rules.push(
          'ytm-promoted-sparkles-web-renderer,ytm-promoted-sparkles-text-search-renderer,' +
          'ytm-companion-ad-renderer,ytm-ad-slot-renderer,ytd-ad-slot-renderer,' +
          'ytm-statement-banner-renderer,ytm-banner-promo-renderer,ytm-mealbar-promo-renderer,' +
          'ytmusic-mealbar-promo-renderer,ytmusic-statement-banner-renderer,' +
          'ytm-in-feed-ad-layout-renderer,ad-slot-renderer,ytd-in-feed-ad-layout-renderer,' +
          'ytd-banner-promo-renderer,ytd-display-ad-renderer,ytd-enforcement-message-view-model,' +
          '.ytp-ad-overlay-container,.ytp-ad-message-container,.ytp-ad-module,' +
          '.ad-created .video-ads,.ytm-paid-content-overlay-renderer,' +
          'ytm-open-app-banner-renderer,.open-app-banner,ytm-app-promo-renderer,' +
          'ytmusic-popup-container tp-yt-paper-dialog[aria-label*="Premium"],' +
          'ytmusic-nav-bar .upgrade-button,a[href*="/premium"],ytm-pivot-bar-item-renderer .pivot-premium' +
          '{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;overflow:hidden!important;}'
        );
      }
      if (c.cookieBlock) {
        rules.push(
          'ytm-consent-bump-v2-renderer,ytd-consent-bump-v2-lightbox,#consent-bump,' +
          '.consent-bump-v2-lightbox{display:none!important;visibility:hidden!important;}'
        );
      }
      if (c.amoled) {
        rules.push(
          'html,body,ytm-app,ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer,' +
          'ytmusic-app,ytmusic-app-layout,ytmusic-nav-bar,ytmusic-player-bar,ytmusic-player-page,' +
          'ytmusic-browse-response,#background.ytmusic-app-layout' +
          '{background:#000000!important;background-color:#000000!important;--yt-spec-base-background:#000000!important;' +
          '--yt-spec-raised-background:#0a0a0a!important;--ytmusic-color-black1:#000000!important;' +
          '--ytmusic-color-black2:#0a0a0a!important;--ytmusic-nav-bar:#000000!important;}'
        );
      }
      if (c.hideShorts && !c.isMusic) {
        rules.push(
          'ytm-reel-shelf-renderer,ytm-shorts-lockup-view-model,ytm-rich-section-renderer:has(ytm-reel-shelf-renderer),' +
          'ytm-pivot-bar-item-renderer:has(.pivot-shorts),a[href^="/shorts"]' +
          '{display:none!important;}'
        );
      }
      if (c.hideComments && !c.isMusic) {
        rules.push(
          'ytm-comment-section-renderer,ytm-comments-entry-point-header-renderer,' +
          'ytm-item-section-renderer[section-identifier="comment-item-section"]' +
          '{display:none!important;}'
        );
      }
      if (c.hideEndCards && !c.isMusic) {
        rules.push('.ytp-ce-element,.ytp-endscreen-content,.ytp-cards-teaser{display:none!important;}');
      }
      if (c.audioOnly) {
        rules.push(
          'video.html5-main-video{opacity:0.01!important;filter:brightness(0)!important;}' +
          '#player-container-id::after{content:"AUDIO ONLY";position:absolute;inset:0;display:flex;align-items:center;' +
          'justify-content:center;color:#9CA3AF;font:600 13px/1 sans-serif;letter-spacing:2px;pointer-events:none;background:#050508;}'
        );
      }
      if (c.musicResponsive) {
        rules.push(
          'html,body{max-width:100vw!important;overflow-x:hidden!important;}' +
          'ytmusic-app-layout{--ytmusic-guide-width:0px!important;--ytmusic-mini-guide-width:0px!important;}' +
          'ytmusic-guide-renderer,#mini-guide-background,#mini-guide{display:none!important;}' +
          '#nav-bar-background,ytmusic-nav-bar{padding-left:8px!important;padding-right:8px!important;}' +
          'ytmusic-nav-bar .center-content{margin:0 4px!important;min-width:0!important;}' +
          'ytmusic-player-bar{height:64px!important;padding:0 6px!important;}' +
          'ytmusic-player-bar .left-controls{min-width:auto!important;}' +
          'ytmusic-player-bar .right-controls{min-width:auto!important;}' +
          'ytmusic-player-bar .volume-slider,ytmusic-player-bar .expand-button{margin:0 2px!important;}' +
          'ytmusic-player-page #main-panel{padding:8px!important;}' +
          'ytmusic-carousel-shelf-renderer,ytmusic-shelf-renderer{padding-left:12px!important;padding-right:12px!important;}'
        );
      }
      return rules.join('\n');
    }

    function applyStyle() {
      try {
        var style = document.getElementById('lyra-injected-style');
        if (!style) {
          style = document.createElement('style');
          style.id = 'lyra-injected-style';
          (document.head || document.documentElement).appendChild(style);
        }
        style.textContent = buildCss(window.__lyraCfg);
        if (window.__lyraCfg.musicResponsive && document.head) {
          var vp = document.querySelector('meta[name="viewport"]');
          if (!vp) {
            vp = document.createElement('meta');
            vp.name = 'viewport';
            document.head.appendChild(vp);
          }
          vp.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no';
        }
      } catch (e) {}
    }

    window.__lyraUpdateConfig = function(newCfg) {
      window.__lyraCfg = newCfg;
      applyStyle();
      applyVideoPrefs();
    };

    if (window.__lyraBootstrapped) {
      applyStyle();
      applyVideoPrefs();
      return;
    }
    window.__lyraBootstrapped = true;

    // 1. Page Visibility API Spoof for uninterrupted background & screen-off playback
    try {
      var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');
      var origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
      Object.defineProperty(document, 'hidden', {
        configurable: true,
        get: function() {
          if (window.__lyraCfg && window.__lyraCfg.bgPlay) return false;
          return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(document) : false;
        }
      });
      Object.defineProperty(document, 'visibilityState', {
        configurable: true,
        get: function() {
          if (window.__lyraCfg && window.__lyraCfg.bgPlay) return 'visible';
          return origVisDesc && origVisDesc.get ? origVisDesc.get.call(document) : 'visible';
        }
      });
      Object.defineProperty(document, 'webkitHidden', {
        configurable: true,
        get: function() {
          if (window.__lyraCfg && window.__lyraCfg.bgPlay) return false;
          return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(document) : false;
        }
      });
      Object.defineProperty(document, 'webkitVisibilityState', {
        configurable: true,
        get: function() {
          if (window.__lyraCfg && window.__lyraCfg.bgPlay) return 'visible';
          return origVisDesc && origVisDesc.get ? origVisDesc.get.call(document) : 'visible';
        }
      });
      var origDocAdd = Document.prototype.addEventListener;
      Document.prototype.addEventListener = function(type, listener, options) {
        if (window.__lyraCfg && window.__lyraCfg.bgPlay &&
            (type === 'visibilitychange' || type === 'webkitvisibilitychange')) {
          return;
        }
        return origDocAdd.call(this, type, listener, options);
      };
      var origWinAdd = Window.prototype.addEventListener;
      Window.prototype.addEventListener = function(type, listener, options) {
        if (window.__lyraCfg && window.__lyraCfg.bgPlay &&
            (type === 'pagehide' || type === 'blur' || type === 'visibilitychange')) {
          return;
        }
        return origWinAdd.call(this, type, listener, options);
      };
    } catch (e) {}

    // 2. InnerTube JSON & Player Response Ad Pruner
    var AD_KEYS = {
      adPlacements: 1,
      playerAds: 1,
      adSlots: 1,
      adBreakHeartbeatParams: 1,
      adBreakParams: 1
    };
    var AD_RENDERERS = {
      adSlotRenderer: 1,
      promotedSparklesWebRenderer: 1,
      promotedSparklesTextSearchRenderer: 1,
      compactPromotedVideoRenderer: 1,
      promotedVideoRenderer: 1,
      displayAdRenderer: 1,
      bannerPromoRenderer: 1,
      statementBannerRenderer: 1,
      mealbarPromoRenderer: 1,
      musicMealbarPromoRenderer: 1,
      inFeedAdLayoutRenderer: 1,
      feedAdMetadataViewModel: 1,
      merchandiseShelfRenderer: 1
    };

    function pruneAds(obj, depth) {
      if (!obj || typeof obj !== 'object' || depth > 14) return 0;
      var removed = 0;
      if (Array.isArray(obj)) {
        for (var i = obj.length - 1; i >= 0; i--) {
          var item = obj[i];
          if (item && typeof item === 'object') {
            var isAdItem = false;
            for (var k in AD_RENDERERS) {
              if (Object.prototype.hasOwnProperty.call(item, k)) {
                isAdItem = true;
                break;
              }
            }
            if (isAdItem) {
              obj.splice(i, 1);
              removed++;
              continue;
            }
            removed += pruneAds(item, depth + 1);
          }
        }
        return removed;
      }
      for (var key in obj) {
        if (!Object.prototype.hasOwnProperty.call(obj, key)) continue;
        if (AD_KEYS[key]) {
          if (Array.isArray(obj[key]) && obj[key].length > 0) removed += obj[key].length;
          else if (obj[key]) removed++;
          delete obj[key];
          continue;
        }
        if (AD_RENDERERS[key]) {
          delete obj[key];
          removed++;
          continue;
        }
        var val = obj[key];
        if (val && typeof val === 'object') {
          removed += pruneAds(val, depth + 1);
        }
      }
      return removed;
    }

    function reportPruned(n) {
      if (n > 0 && window.LyraBridge && window.LyraBridge.onAdsPruned) {
        try { window.LyraBridge.onAdsPruned(n); } catch (e) {}
      }
    }

    // Hook JSON.parse for ytInitialPlayerResponse / InnerTube payloads
    try {
      var origJsonParse = JSON.parse;
      JSON.parse = function(text, reviver) {
        var parsed = origJsonParse.call(this, text, reviver);
        if (window.__lyraCfg && window.__lyraCfg.adBlock && parsed && typeof parsed === 'object') {
          if (parsed.adPlacements || parsed.playerAds || parsed.adSlots || parsed.contents || parsed.responseContext) {
            var r = pruneAds(parsed, 0);
            if (r > 0) reportPruned(r);
          }
        }
        return parsed;
      };
    } catch (e) {}

    // Hook window.fetch for /youtubei/v1/*
    try {
      var origFetch = window.fetch;
      if (origFetch) {
        window.fetch = function(input, init) {
          var url = typeof input === 'string' ? input : (input && input.url ? input.url : '');
          var p = origFetch.apply(this, arguments);
          if (!window.__lyraCfg || !window.__lyraCfg.adBlock) return p;
          if (url.indexOf('/youtubei/v1/player') !== -1 ||
              url.indexOf('/youtubei/v1/next') !== -1 ||
              url.indexOf('/youtubei/v1/browse') !== -1 ||
              url.indexOf('/youtubei/v1/search') !== -1) {
            return p.then(function(resp) {
              try {
                var clone = resp.clone();
                return clone.json().then(function(data) {
                  var r = pruneAds(data, 0);
                  if (r > 0) reportPruned(r);
                  return new Response(JSON.stringify(data), {
                    status: resp.status,
                    statusText: resp.statusText,
                    headers: resp.headers
                  });
                }).catch(function() { return resp; });
              } catch (e) { return resp; }
            });
          }
          return p;
        };
      }
    } catch (e) {}

    // Prune already-present globals if page started parsing before hook
    try {
      if (window.__lyraCfg.adBlock) {
        if (window.ytInitialPlayerResponse) reportPruned(pruneAds(window.ytInitialPlayerResponse, 0));
        if (window.ytInitialData) reportPruned(pruneAds(window.ytInitialData, 0));
      }
    } catch (e) {}

    // 3. SponsorBlock & Return YouTube Dislike state
    var sbVideoId = '';
    var sbSegments = [];
    var sbSkippedKeys = {};
    var lastRequestedVideoId = '';
    var rydLabels = {};

    window.__lyraApplySponsorSegments = function(vid, jsonStr) {
      try {
        sbVideoId = vid;
        sbSegments = JSON.parse(jsonStr || '[]') || [];
        sbSkippedKeys = {};
      } catch (e) { sbSegments = []; }
    };

    window.__lyraApplyDislike = function(vid, label) {
      if (!vid || !label) return;
      rydLabels[vid] = label;
      injectDislikeLabel(label);
    };

    function injectDislikeLabel(label) {
      if (!label || !window.__lyraCfg || !window.__lyraCfg.ryd || window.__lyraCfg.isMusic) return;
      try {
        var selectors = [
          'dislike-button-view-model button',
          'button[aria-label*="Dislike"]',
          'button[aria-label*="Beğenme"]',
          'button[aria-label*="dislike"]'
        ];
        var btn = null;
        for (var i = 0; i < selectors.length; i++) {
          btn = document.querySelector(selectors[i]);
          if (btn) break;
        }
        if (!btn) return;
        var span = btn.querySelector('.lyra-ryd-count');
        if (!span) {
          span = document.createElement('span');
          span.className = 'lyra-ryd-count';
          span.style.cssText = 'margin-left:5px;font-size:12px;font-weight:600;opacity:0.92;';
          btn.appendChild(span);
        }
        if (span.textContent !== label) span.textContent = label;
      } catch (e) {}
    }

    function extractVideoId() {
      try {
        var u = new URL(location.href);
        var v = u.searchParams.get('v');
        if (v && v.length >= 8) return v;
        if (u.pathname.indexOf('/shorts/') === 0) {
          var part = u.pathname.split('/')[2];
          if (part && part.length >= 8) return part;
        }
      } catch (e) {}
      return '';
    }

    function maybeRedirectShorts() {
      try {
        var c = window.__lyraCfg;
        if (c && c.redirectShorts && !c.isMusic && location.pathname.indexOf('/shorts/') === 0) {
          var part = location.pathname.split('/')[2];
          if (part && part.length >= 8) {
            location.replace('/watch?v=' + encodeURIComponent(part));
          }
        }
      } catch (e) {}
    }

    function getVideo() {
      return document.querySelector('video.html5-main-video') || document.querySelector('video');
    }

    function applyVideoPrefs() {
      try {
        var v = getVideo();
        if (!v || !window.__lyraCfg) return;
        var isAd = isAdPlaying();
        if (!isAd) {
          if (Math.abs(v.playbackRate - window.__lyraCfg.speed) > 0.01) {
            v.playbackRate = window.__lyraCfg.speed;
          }
          v.loop = !!window.__lyraCfg.loop;
        }
      } catch (e) {}
    }

    function isAdPlaying() {
      try {
        var player = document.querySelector('.html5-video-player, #movie_player');
        if (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'))) {
          return true;
        }
        if (document.querySelector('.ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern')) {
          return true;
        }
      } catch (e) {}
      return false;
    }

    var adWasMuted = false;
    var adSkipCooldown = 0;

    function neutralizeActiveAd() {
      if (!window.__lyraCfg || !window.__lyraCfg.adBlock) return;
      try {
        var skipBtn = document.querySelector(
          '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, button.ytp-ad-skip-button-modern, .ytp-ad-overlay-close-button'
        );
        if (skipBtn) {
          skipBtn.click();
          if (Date.now() - adSkipCooldown > 1500) {
            adSkipCooldown = Date.now();
            reportPruned(1);
          }
        }
        var v = getVideo();
        if (isAdPlaying()) {
          if (v) {
            if (!v.muted) { v.muted = true; adWasMuted = true; }
            if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.15) {
              v.currentTime = v.duration;
            } else {
              v.playbackRate = 16.0;
            }
          }
        } else if (adWasMuted && v) {
          v.muted = false;
          adWasMuted = false;
          applyVideoPrefs();
        }
      } catch (e) {}
    }

    // 4. Auto-dismiss Cookie Consent & "Are you still watching?" dialogs
    function dismissDialogs() {
      try {
        var c = window.__lyraCfg || {};
        if (c.cookieBlock) {
          var rejectBtns = document.querySelectorAll(
            'button[aria-label*="Reject all"],button[aria-label*="reject all"],' +
            'button[aria-label*="Tümünü reddet"],button[aria-label*="Reddet"],' +
            'form[action*="consent.youtube.com"] button'
          );
          for (var i = 0; i < rejectBtns.length; i++) {
            var b = rejectBtns[i];
            var txt = (b.textContent || b.getAttribute('aria-label') || '').toLowerCase();
            if (txt.indexOf('reject') !== -1 || txt.indexOf('reddet') !== -1 || txt.indexOf('decline') !== -1) {
              b.click();
              break;
            }
          }
        }
        // Auto-continue "Video paused. Continue watching?" / "Are you still watching?"
        var confirmDialog = document.querySelector('ytmusic-you-there-renderer, yt-confirm-dialog-renderer');
        if (confirmDialog && confirmDialog.offsetParent !== null) {
          var yesBtn = confirmDialog.querySelector('#confirm-button button, button[aria-label*="Yes"], button[aria-label*="Evet"], yt-button-renderer#confirm-button');
          if (yesBtn) yesBtn.click();
        }
      } catch (e) {}
    }

    // 5. Media Metadata & Playback State Bridge to Android MediaSession
    var lastStateSig = '';
    function syncMediaState(force) {
      try {
        var v = getVideo();
        var vid = extractVideoId();
        if (vid && vid !== lastRequestedVideoId) {
          lastRequestedVideoId = vid;
          if (window.LyraBridge && window.LyraBridge.onVideoChanged) {
            window.LyraBridge.onVideoChanged(vid);
          }
        }
        if (vid && rydLabels[vid]) {
          injectDislikeLabel(rydLabels[vid]);
        }

        // Check SponsorBlock segments
        if (v && !v.paused && !isAdPlaying() && window.__lyraCfg && window.__lyraCfg.sponsorBlock &&
            vid && vid === sbVideoId && sbSegments.length > 0) {
          var t = v.currentTime;
          for (var i = 0; i < sbSegments.length; i++) {
            var seg = sbSegments[i];
            var key = vid + ':' + seg.start + ':' + seg.end;
            if (!sbSkippedKeys[key] && t >= seg.start && t < seg.end - 0.35) {
              sbSkippedKeys[key] = true;
              v.currentTime = seg.end;
              var saved = Math.max(1, Math.round(seg.end - t));
              if (window.LyraBridge && window.LyraBridge.onSponsorSkipped) {
                window.LyraBridge.onSponsorSkipped(seg.cat || 'sponsor', saved);
              }
              break;
            }
          }
        }

        var msMeta = (navigator.mediaSession && navigator.mediaSession.metadata) || null;
        var title = (msMeta && msMeta.title) || '';
        var artist = (msMeta && msMeta.artist) || '';
        var artwork = '';
        if (msMeta && msMeta.artwork && msMeta.artwork.length > 0) {
          artwork = msMeta.artwork[msMeta.artwork.length - 1].src || '';
        }
        if (!title) {
          var titleEl = document.querySelector(
            'ytmusic-player-bar .title, h2.slim-video-information-title, .slim-video-metadata-header h2, h1.title'
          );
          title = (titleEl && titleEl.textContent || document.title || '').replace(/\s*-\s*YouTube(\s*Music)?$/i, '').trim();
        }
        if (!artist) {
          var artistEl = document.querySelector(
            'ytmusic-player-bar .byline, .slim-owner-channel-name, ytm-slim-owner-renderer .slim-owner-channel-name'
          );
          artist = (artistEl && artistEl.textContent || '').trim();
        }
        if (!artwork && vid) {
          artwork = 'https://i.ytimg.com/vi/' + vid + '/hqdefault.jpg';
        }

        var playing = !!(v && !v.paused && !v.ended && v.readyState >= 2);
        var dur = (v && isFinite(v.duration)) ? Math.floor(v.duration * 1000) : 0;
        var pos = (v && isFinite(v.currentTime)) ? Math.floor(v.currentTime * 1000) : 0;
        var sig = vid + '|' + title + '|' + artist + '|' + playing + '|' + Math.floor(pos / 2000) + '|' + dur;
        if (force || sig !== lastStateSig) {
          lastStateSig = sig;
          if (window.LyraBridge && window.LyraBridge.onMediaState) {
            window.LyraBridge.onMediaState(
              vid,
              title,
              artist,
              artwork,
              playing,
              pos,
              dur,
              !!(window.__lyraCfg && window.__lyraCfg.isMusic)
            );
          }
        }
      } catch (e) {}
    }

    // 6. Native-to-JS Playback Control Entrypoint
    window.__lyraControl = function(cmd) {
      try {
        var v = getVideo();
        if (cmd === 'play') {
          if (v) v.play();
        } else if (cmd === 'pause') {
          if (v) v.pause();
        } else if (cmd === 'toggle') {
          if (v) { if (v.paused) v.play(); else v.pause(); }
        } else if (cmd === 'next') {
          var nextBtn = document.querySelector(
            'ytmusic-player-bar .next-button, .ytp-next-button, button[aria-label*="Next"], button[aria-label*="Sonraki"]'
          );
          if (nextBtn) nextBtn.click();
          else if (v && isFinite(v.duration)) v.currentTime = Math.min(v.duration, v.currentTime + 15);
        } else if (cmd === 'prev') {
          var prevBtn = document.querySelector(
            'ytmusic-player-bar .previous-button, .ytp-prev-button, button[aria-label*="Previous"], button[aria-label*="Önceki"]'
          );
          if (v && v.currentTime > 4) { v.currentTime = 0; }
          else if (prevBtn) prevBtn.click();
          else if (v) v.currentTime = Math.max(0, v.currentTime - 15);
        } else if (cmd.indexOf('seek:') === 0) {
          var ms = parseFloat(cmd.substring(5));
          if (v && isFinite(ms)) v.currentTime = Math.max(0, ms / 1000.0);
        } else if (cmd === 'endOfTrackPause') {
          if (v) {
            v.addEventListener('ended', function onEnd() {
              v.removeEventListener('ended', onEnd);
              v.pause();
            });
          }
        }
        setTimeout(function() { syncMediaState(true); }, 120);
      } catch (e) {}
    };

    // Bind video listeners lazily as DOM changes
    var boundVideo = null;
    function ensureVideoBindings() {
      var v = getVideo();
      if (!v || v === boundVideo) return;
      boundVideo = v;
      applyVideoPrefs();
      v.addEventListener('play', function() { applyVideoPrefs(); syncMediaState(true); });
      v.addEventListener('pause', function() { syncMediaState(true); });
      v.addEventListener('loadedmetadata', function() { applyVideoPrefs(); syncMediaState(true); });
      v.addEventListener('ended', function() { syncMediaState(true); });
      v.addEventListener('timeupdate', function() {
        neutralizeActiveAd();
        syncMediaState(false);
      });
    }

    applyStyle();
    maybeRedirectShorts();
    ensureVideoBindings();

    // Lightweight periodic guard (500ms) for SPA navigation, ad failsafe, and dialogs
    setInterval(function() {
      applyStyle();
      maybeRedirectShorts();
      ensureVideoBindings();
      neutralizeActiveAd();
      dismissDialogs();
      syncMediaState(false);
    }, 500);
  } catch (err) {}
})();
""".trimIndent()
    }
}
