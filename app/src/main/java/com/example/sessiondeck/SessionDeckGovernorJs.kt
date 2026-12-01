package com.example.sessiondeck

/**
 * Generates the document-start and runtime-update JavaScript powering Session Deck's
 * Max Power-Saving Stack and Anti-Disconnect Architecture:
 *
 * 1. Staggered Sub-1-FPS & 0 FPS (30s) requestAnimationFrame governor with per-slot phase offset
 *    ((slotId - 1) / 6) * intervalMs and instant 60 FPS native bypass + 16ms queue flush on wake.
 * 2. WebGL context creation downgrade (antialias=false, powerPreference='low-power',
 *    preserveDrawingBuffer=false, desynchronized=false) + capture-phase webglcontextlost guard.
 * 3. Full WebGL State/IPC Freeze across WebGLRenderingContext & WebGL2RenderingContext (16 draw/clear
 *    calls + ~55 high-frequency void state/uniform/vertex/buffer calls) with ordered 4-binding wake
 *    replay (bindFramebuffer -> useProgram -> bindVertexArray -> viewport) + 80ms resize event.
 * 4. Background-only dynamic window.devicePixelRatio getter (native origDpr when viewed).
 * 5. Game AudioContext suspension & <audio>/<video> muting + unwrapped silent WebAudio anti-freeze
 *    anchor (GainNode 0.0001) + indefinite navigator.locks Web Lock.
 * 6. CSS animation freeze (<style id="__sd_css_freeze">) + conservative setInterval clamp (<50ms -> 250ms).
 * 7. Anti-idle Page Visibility & Focus spoofing + event listener drop.
 * 8. WebSocket open-count / message tracker + @JavascriptInterface heartbeat + __sdNativeKeepAlivePump().
 */
object SessionDeckGovernorJs {

    fun buildDocumentStartScript(
        slotId: Int,
        config: CoolingConfig,
        isBackground: Boolean
    ): String {
        val cfgObj = buildConfigLiteral(slotId, config, isBackground)
        return """
(function() {
  var cfg = $cfgObj;
  if (window.__sessionDeckInstalled) {
    if (typeof window.__sdApplyConfig === 'function') {
      window.__sdApplyConfig(cfg, false);
    }
    return;
  }
  window.__sessionDeckInstalled = true;
  window.__sdCfg = cfg;

  var nativeRAF = window.requestAnimationFrame ? window.requestAnimationFrame.bind(window) : function(cb){ return setTimeout(function(){ cb(performance.now()); }, 16); };
  var nativeCancelRAF = window.cancelAnimationFrame ? window.cancelAnimationFrame.bind(window) : clearTimeout;
  var origSetInterval = window.setInterval.bind(window);
  var origAudioCtx = window.AudioContext || window.webkitAudioContext || null;
  var origDpr = (typeof window.devicePixelRatio === 'number' && window.devicePixelRatio > 0) ? window.devicePixelRatio : 1;

  // 1. Dynamic background-only devicePixelRatio getter (always crisp native DPR when viewed)
  try {
    Object.defineProperty(window, 'devicePixelRatio', {
      configurable: true,
      get: function() {
        var c = window.__sdCfg;
        if (!c || !c.isBackground) return origDpr;
        var scale = typeof c.resScale === 'number' ? c.resScale : 0.5;
        return Math.max(0.5, Math.min(origDpr, origDpr * scale));
      }
    });
  } catch (e) {}

  // 2. Anti-Idle Page Visibility & Focus Spoofing
  function defineReadonly(obj, prop, getter) {
    try {
      Object.defineProperty(obj, prop, { configurable: true, get: getter });
    } catch (e) {}
  }
  defineReadonly(document, 'hidden', function() { return false; });
  defineReadonly(document, 'webkitHidden', function() { return false; });
  defineReadonly(document, 'visibilityState', function() { return 'visible'; });
  defineReadonly(document, 'webkitVisibilityState', function() { return 'visible'; });
  try {
    document.hasFocus = function() { return true; };
  } catch (e) {}

  var blockedEvents = {
    visibilitychange: true,
    webkitvisibilitychange: true,
    pagehide: true,
    blur: true,
    freeze: true
  };
  function wrapAddEventListener(target) {
    if (!target || typeof target.addEventListener !== 'function') return;
    var origAdd = target.addEventListener;
    target.addEventListener = function(type, listener, options) {
      if (typeof type === 'string' && blockedEvents[type.toLowerCase()]) {
        return;
      }
      return origAdd.call(this, type, listener, options);
    };
  }
  wrapAddEventListener(document);
  wrapAddEventListener(window);

  // 3. Staggered Sub-1-FPS & 0 FPS (30s) requestAnimationFrame Governor
  var rafNextId = 1;
  var rafQueue = new Map();
  var rafBatchTimer = null;
  var lastRafFlushMs = Date.now();

  function computePhaseDelay(intervalMs) {
    var slot = (window.__sdCfg && window.__sdCfg.slotId) ? window.__sdCfg.slotId : 1;
    var offset = Math.floor(((slot - 1) / 6) * intervalMs);
    var now = Date.now();
    var elapsed = now - lastRafFlushMs;
    if (elapsed >= intervalMs) return 16;
    var mod = (now + offset) % intervalMs;
    var wait = intervalMs - mod;
    return Math.max(32, Math.min(intervalMs, wait));
  }

  function flushQueuedRaf(forceNow) {
    if (rafBatchTimer !== null) {
      clearTimeout(rafBatchTimer);
      rafBatchTimer = null;
    }
    if (rafQueue.size === 0) return;
    lastRafFlushMs = Date.now();
    var entries = Array.from(rafQueue.entries());
    rafQueue.clear();
    var ts = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
    for (var i = 0; i < entries.length; i++) {
      try {
        entries[i][1](ts);
      } catch (err) {}
    }
  }

  function scheduleRafBatch() {
    if (rafBatchTimer !== null) return;
    var c = window.__sdCfg;
    if (!c || !c.isBackground || c.tickIntervalMs <= 20) {
      rafBatchTimer = setTimeout(function() { flushQueuedRaf(true); }, 16);
      return;
    }
    var delayMs = computePhaseDelay(c.tickIntervalMs);
    rafBatchTimer = setTimeout(function() { flushQueuedRaf(false); }, delayMs);
  }

  window.requestAnimationFrame = function(cb) {
    if (typeof cb !== 'function') return 0;
    var c = window.__sdCfg;
    if (!c || !c.isBackground || c.tickIntervalMs <= 20) {
      return nativeRAF(cb);
    }
    var id = rafNextId++;
    rafQueue.set(id, cb);
    scheduleRafBatch();
    return id;
  };

  window.cancelAnimationFrame = function(id) {
    if (rafQueue.has(id)) {
      rafQueue.delete(id);
      return;
    }
    try { nativeCancelRAF(id); } catch (e) {}
  };

  // 4. WebGL Context Creation Downgrade + Full State/IPC Freeze + 4-Binding Wake Replay
  var trackedContexts = [];
  var contextStates = typeof WeakMap !== 'undefined' ? new WeakMap() : null;

  function ensureTrackedContext(ctx) {
    if (!ctx || !contextStates) return null;
    var st = contextStates.get(ctx);
    if (!st) {
      st = {
        program: null,
        hasProgram: false,
        framebufferTarget: null,
        framebuffer: null,
        hasFramebuffer: false,
        vao: null,
        hasVao: false,
        viewport: null
      };
      contextStates.set(ctx, st);
      trackedContexts.push(ctx);
      if (trackedContexts.length > 24) {
        trackedContexts.shift();
      }
    }
    return st;
  }

  var origGetContext = HTMLCanvasElement.prototype.getContext;
  HTMLCanvasElement.prototype.getContext = function(type, attrs) {
    var lower = (typeof type === 'string') ? type.toLowerCase() : '';
    var isWebGl = (lower === 'webgl' || lower === 'webgl2' || lower === 'experimental-webgl');
    if (isWebGl) {
      var patched = Object.assign({}, attrs || {}, {
        antialias: false,
        powerPreference: 'low-power',
        preserveDrawingBuffer: false,
        desynchronized: false
      });
      if (!this.__sdContextLostBound) {
        this.__sdContextLostBound = true;
        try {
          this.addEventListener('webglcontextlost', function(ev) {
            if (window.__sdCfg && window.__sdCfg.isBackground) {
              ev.preventDefault();
              if (typeof ev.stopImmediatePropagation === 'function') {
                ev.stopImmediatePropagation();
              }
            }
          }, true);
        } catch (e) {}
      }
      var ctx = origGetContext.call(this, type, patched);
      if (ctx) ensureTrackedContext(ctx);
      return ctx;
    }
    return origGetContext.call(this, type, attrs);
  };

  var drawFreezeMethods = [
    'drawElements', 'drawArrays', 'drawElementsInstanced', 'drawArraysInstanced',
    'drawRangeElements', 'clear', 'clearColor', 'clearDepth', 'clearStencil',
    'blitFramebuffer', 'generateMipmap', 'flush', 'finish',
    'copyTexImage2D', 'copyTexSubImage2D', 'invalidateFramebuffer'
  ];

  var ipcFreezeMethods = [
    'uniform1f', 'uniform2f', 'uniform3f', 'uniform4f',
    'uniform1fv', 'uniform2fv', 'uniform3fv', 'uniform4fv',
    'uniform1i', 'uniform2i', 'uniform3i', 'uniform4i',
    'uniform1iv', 'uniform2iv', 'uniform3iv', 'uniform4iv',
    'uniform1ui', 'uniform2ui', 'uniform3ui', 'uniform4ui',
    'uniform1uiv', 'uniform2uiv', 'uniform3uiv', 'uniform4uiv',
    'uniformMatrix2fv', 'uniformMatrix3fv', 'uniformMatrix4fv',
    'uniformMatrix2x3fv', 'uniformMatrix3x2fv', 'uniformMatrix2x4fv',
    'uniformMatrix4x2fv', 'uniformMatrix3x4fv', 'uniformMatrix4x3fv',
    'vertexAttrib1f', 'vertexAttrib2f', 'vertexAttrib3f', 'vertexAttrib4f',
    'vertexAttrib1fv', 'vertexAttrib2fv', 'vertexAttrib3fv', 'vertexAttrib4fv',
    'vertexAttribPointer', 'vertexAttribIPointer', 'vertexAttribDivisor',
    'enableVertexAttribArray', 'disableVertexAttribArray',
    'enable', 'disable',
    'blendFunc', 'blendFuncSeparate', 'blendEquation', 'blendEquationSeparate', 'blendColor',
    'depthFunc', 'depthMask', 'depthRange', 'colorMask',
    'stencilFunc', 'stencilFuncSeparate', 'stencilMask', 'stencilMaskSeparate',
    'stencilOp', 'stencilOpSeparate',
    'cullFace', 'frontFace', 'scissor', 'lineWidth', 'polygonOffset',
    'activeTexture', 'bindTexture', 'bindSampler',
    'bufferSubData', 'texSubImage2D', 'texSubImage3D'
  ];

  function patchWebGlPrototype(proto) {
    if (!proto || proto.__sdPatched) return;
    proto.__sdPatched = true;

    for (var i = 0; i < drawFreezeMethods.length; i++) {
      (function(name) {
        var orig = proto[name];
        if (typeof orig !== 'function') return;
        proto[name] = function() {
          var c = window.__sdCfg;
          if (c && c.isBackground && c.skipDraw) return;
          return orig.apply(this, arguments);
        };
      })(drawFreezeMethods[i]);
    }

    for (var j = 0; j < ipcFreezeMethods.length; j++) {
      (function(name) {
        var orig = proto[name];
        if (typeof orig !== 'function') return;
        proto[name] = function() {
          var c = window.__sdCfg;
          if (c && c.isBackground && c.skipDraw && c.fullIpcFreeze) return;
          return orig.apply(this, arguments);
        };
      })(ipcFreezeMethods[j]);
    }

    // Track 4 structural bindings for zero-artifact wake replay
    var origBindFb = proto.bindFramebuffer;
    if (typeof origBindFb === 'function') {
      proto.__sdOrigBindFramebuffer = origBindFb;
      proto.bindFramebuffer = function(target, fb) {
        var st = ensureTrackedContext(this);
        if (st) { st.framebufferTarget = target; st.framebuffer = fb; st.hasFramebuffer = true; }
        var c = window.__sdCfg;
        if (c && c.isBackground && c.skipDraw && c.fullIpcFreeze) return;
        return origBindFb.apply(this, arguments);
      };
    }

    var origUseProgram = proto.useProgram;
    if (typeof origUseProgram === 'function') {
      proto.__sdOrigUseProgram = origUseProgram;
      proto.useProgram = function(prog) {
        var st = ensureTrackedContext(this);
        if (st) { st.program = prog; st.hasProgram = true; }
        var c = window.__sdCfg;
        if (c && c.isBackground && c.skipDraw && c.fullIpcFreeze) return;
        return origUseProgram.apply(this, arguments);
      };
    }

    var origBindVao = proto.bindVertexArray;
    if (typeof origBindVao === 'function') {
      proto.__sdOrigBindVertexArray = origBindVao;
      proto.bindVertexArray = function(vao) {
        var st = ensureTrackedContext(this);
        if (st) { st.vao = vao; st.hasVao = true; }
        var c = window.__sdCfg;
        if (c && c.isBackground && c.skipDraw && c.fullIpcFreeze) return;
        return origBindVao.apply(this, arguments);
      };
    }

    var origViewport = proto.viewport;
    if (typeof origViewport === 'function') {
      proto.__sdOrigViewport = origViewport;
      proto.viewport = function(x, y, w, h) {
        var st = ensureTrackedContext(this);
        if (st) { st.viewport = [x, y, w, h]; }
        var c = window.__sdCfg;
        if (c && c.isBackground && c.skipDraw && c.fullIpcFreeze) return;
        return origViewport.apply(this, arguments);
      };
    }
  }

  if (typeof WebGLRenderingContext !== 'undefined') patchWebGlPrototype(WebGLRenderingContext.prototype);
  if (typeof WebGL2RenderingContext !== 'undefined') patchWebGlPrototype(WebGL2RenderingContext.prototype);

  function replayTrackedWebGlStates() {
    if (!contextStates) return;
    for (var i = 0; i < trackedContexts.length; i++) {
      var ctx = trackedContexts[i];
      if (!ctx) continue;
      try {
        if (typeof ctx.isContextLost === 'function' && ctx.isContextLost()) continue;
        var st = contextStates.get(ctx);
        if (!st) continue;
        // Strict replay order: bindFramebuffer -> useProgram -> bindVertexArray -> viewport
        if (st.hasFramebuffer && typeof ctx.__sdOrigBindFramebuffer === 'function') {
          ctx.__sdOrigBindFramebuffer.call(ctx, st.framebufferTarget, st.framebuffer);
        }
        if (st.hasProgram && typeof ctx.__sdOrigUseProgram === 'function') {
          ctx.__sdOrigUseProgram.call(ctx, st.program);
        }
        if (st.hasVao && typeof ctx.__sdOrigBindVertexArray === 'function') {
          ctx.__sdOrigBindVertexArray.call(ctx, st.vao);
        }
        if (st.viewport && typeof ctx.__sdOrigViewport === 'function') {
          ctx.__sdOrigViewport.apply(ctx, st.viewport);
        }
      } catch (e) {}
    }
  }

  // 5. Game AudioContext Suspension + Silent Unwrapped WebAudio Anti-Freeze Anchor
  var gameAudioContexts = [];
  if (origAudioCtx) {
    var WrappedAudioCtx = function() {
      var inst = new (Function.prototype.bind.apply(origAudioCtx, [null].concat(Array.prototype.slice.call(arguments))))();
      gameAudioContexts.push(inst);
      if (window.__sdCfg && window.__sdCfg.muteAllAudio && typeof inst.suspend === 'function') {
        try { inst.suspend(); } catch (e) {}
      }
      return inst;
    };
    WrappedAudioCtx.prototype = origAudioCtx.prototype;
    try { window.AudioContext = WrappedAudioCtx; } catch (e) {}
    try { window.webkitAudioContext = WrappedAudioCtx; } catch (e) {}
  }

  function applyMediaAudioMute(shouldMute) {
    try {
      for (var i = 0; i < gameAudioContexts.length; i++) {
        var ac = gameAudioContexts[i];
        if (!ac) continue;
        if (shouldMute && ac.state !== 'suspended' && typeof ac.suspend === 'function') {
          ac.suspend().catch(function(){});
        } else if (!shouldMute && ac.state === 'suspended' && typeof ac.resume === 'function') {
          ac.resume().catch(function(){});
        }
      }
    } catch (e) {}
    try {
      var els = document.querySelectorAll('audio, video');
      for (var j = 0; j < els.length; j++) {
        els[j].muted = !!shouldMute;
      }
    } catch (e) {}
  }

  // Silent WebAudio anti-freeze anchor using UNWRAPPED original AudioContext (Chromium native mute blocks speaker)
  var anchorStarted = false;
  function ensureSilentAudioAnchor() {
    if (anchorStarted || !origAudioCtx) return;
    try {
      var ac = new origAudioCtx();
      var buffer = ac.createBuffer(1, ac.sampleRate, ac.sampleRate);
      var src = ac.createBufferSource();
      src.buffer = buffer;
      src.loop = true;
      var gain = ac.createGain();
      gain.gain.value = 0.0001;
      src.connect(gain);
      gain.connect(ac.destination);
      src.start(0);
      anchorStarted = true;
      window.__sdAnchorCtx = ac;
    } catch (e) {}
  }

  // Indefinite Web Lock anti-freeze anchor
  function ensureWebLock() {
    try {
      if (navigator.locks && typeof navigator.locks.request === 'function' && !window.__sdLockRequested) {
        window.__sdLockRequested = true;
        navigator.locks.request('keep_alive_' + cfg.slotId, function() {
          return new Promise(function() {});
        }).catch(function() {});
      }
    } catch (e) {}
  }

  // 6. CSS Animation Freeze + Conservative setInterval Clamp (<50ms -> 250ms only)
  function applyCssFreeze(shouldFreeze) {
    try {
      var existing = document.getElementById('__sd_css_freeze');
      if (shouldFreeze) {
        if (!existing) {
          var style = document.createElement('style');
          style.id = '__sd_css_freeze';
          style.textContent = '*, *::before, *::after { animation-duration: 0.001ms !important; animation-iteration-count: 1 !important; transition-duration: 0.001ms !important; }';
          var parent = document.head || document.documentElement;
          if (parent) parent.appendChild(style);
        }
      } else if (existing && existing.parentNode) {
        existing.parentNode.removeChild(existing);
      }
    } catch (e) {}
  }

  window.setInterval = function(fn, delay) {
    var c = window.__sdCfg;
    var ms = Number(delay);
    if (c && c.isBackground && c.clampSpinTimers && !isNaN(ms) && ms >= 0 && ms < 50) {
      var args = Array.prototype.slice.call(arguments, 2);
      return origSetInterval.apply(window, [fn, 250].concat(args));
    }
    return origSetInterval.apply(window, arguments);
  };

  // 7. WebSocket Watchdog Tracker + Native Heartbeat Bridge
  var wsOpenCount = 0;
  var everConnected = false;
  var lastWsMsgMs = 0;

  function reportHeartbeat() {
    try {
      if (window.__sdBridge && typeof window.__sdBridge.onHeartbeat === 'function') {
        window.__sdBridge.onHeartbeat(
          window.__sdCfg ? window.__sdCfg.slotId : cfg.slotId,
          wsOpenCount,
          everConnected,
          lastWsMsgMs
        );
      }
    } catch (e) {}
  }

  if (typeof window.WebSocket === 'function') {
    var NativeWS = window.WebSocket;
    var WrappedWS = function(url, protocols) {
      var ws = (protocols !== undefined) ? new NativeWS(url, protocols) : new NativeWS(url);
      var countedOpen = false;
      ws.addEventListener('open', function() {
        if (!countedOpen) {
          countedOpen = true;
          wsOpenCount++;
          everConnected = true;
          lastWsMsgMs = Date.now();
          reportHeartbeat();
        }
      });
      ws.addEventListener('message', function() {
        lastWsMsgMs = Date.now();
      });
      ws.addEventListener('close', function() {
        if (countedOpen) {
          countedOpen = false;
          wsOpenCount = Math.max(0, wsOpenCount - 1);
          reportHeartbeat();
        }
      });
      ws.addEventListener('error', function() {
        reportHeartbeat();
      });
      return ws;
    };
    WrappedWS.prototype = NativeWS.prototype;
    WrappedWS.CONNECTING = NativeWS.CONNECTING;
    WrappedWS.OPEN = NativeWS.OPEN;
    WrappedWS.CLOSING = NativeWS.CLOSING;
    WrappedWS.CLOSED = NativeWS.CLOSED;
    window.WebSocket = WrappedWS;
  }

  // 8. Runtime Config Updater + Native 5s Keep-Alive Pump
  window.__sdApplyConfig = function(nextCfg, isWake) {
    var prevBg = window.__sdCfg ? window.__sdCfg.isBackground : true;
    window.__sdCfg = Object.assign({}, window.__sdCfg || {}, nextCfg || {});
    var c = window.__sdCfg;
    applyCssFreeze(c.isBackground && c.cssFreeze);
    applyMediaAudioMute(c.muteAllAudio);
    ensureWebLock();
    ensureSilentAudioAnchor();

    if (!c.isBackground && (isWake || prevBg)) {
      replayTrackedWebGlStates();
      if (rafQueue.size > 0) {
        setTimeout(function() { flushQueuedRaf(true); }, 16);
      }
      setTimeout(function() {
        try { window.dispatchEvent(new Event('resize')); } catch (e) {}
      }, 80);
    } else if (c.isBackground && rafQueue.size > 0) {
      if (rafBatchTimer !== null) {
        clearTimeout(rafBatchTimer);
        rafBatchTimer = null;
      }
      scheduleRafBatch();
    }
    reportHeartbeat();
  };

  window.__sdNativeKeepAlivePump = function() {
    ensureWebLock();
    ensureSilentAudioAnchor();
    if (window.__sdAnchorCtx && window.__sdAnchorCtx.state === 'suspended') {
      try { window.__sdAnchorCtx.resume().catch(function(){}); } catch (e) {}
    }
    var c = window.__sdCfg;
    if (c && c.isBackground && rafQueue.size > 0) {
      var elapsed = Date.now() - lastRafFlushMs;
      if (elapsed >= c.tickIntervalMs) {
        flushQueuedRaf(true);
      }
    }
    reportHeartbeat();
    return 'ok:' + wsOpenCount;
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', function() {
      window.__sdApplyConfig(window.__sdCfg, false);
    });
  } else {
    window.__sdApplyConfig(window.__sdCfg, false);
  }
  origSetInterval(reportHeartbeat, 4000);
})();
        """.trimIndent()
    }

    fun buildUpdateConfigScript(
        slotId: Int,
        config: CoolingConfig,
        isBackground: Boolean,
        isWakeTransition: Boolean
    ): String {
        val cfgObj = buildConfigLiteral(slotId, config, isBackground)
        return "if(typeof window.__sdApplyConfig==='function'){window.__sdApplyConfig($cfgObj, $isWakeTransition);}"
    }

    fun buildNativePumpScript(): String =
        "if(typeof window.__sdNativeKeepAlivePump==='function'){window.__sdNativeKeepAlivePump();}"

    private fun buildConfigLiteral(
        slotId: Int,
        config: CoolingConfig,
        isBackground: Boolean
    ): String {
        val effectiveTick = if (isBackground) config.tickIntervalMs.coerceAtLeast(16L) else 16L
        val effectiveScale = if (isBackground) config.resScale.coerceIn(0.50f, 1.0f) else 1.0f
        val effectiveSkipDraw = isBackground && config.skipDraw
        val effectiveFullIpc = isBackground && config.skipDraw && config.fullIpcFreeze
        val effectiveCssFreeze = isBackground && config.cssFreeze
        val effectiveMute = config.muteAllAudio
        val effectiveClamp = isBackground && config.clampSpinTimers
        return "{" +
            "slotId:$slotId," +
            "isBackground:$isBackground," +
            "tickIntervalMs:$effectiveTick," +
            "resScale:$effectiveScale," +
            "skipDraw:$effectiveSkipDraw," +
            "fullIpcFreeze:$effectiveFullIpc," +
            "muteAllAudio:$effectiveMute," +
            "cssFreeze:$effectiveCssFreeze," +
            "clampSpinTimers:$effectiveClamp" +
            "}"
    }
}
