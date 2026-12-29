/* MYPOT PLAYER native gesture bridge. Safe fallback when opened outside Android. */
(function (w) {
  'use strict';
  var nativeApi = w.POT7NativeGestureNative;
  function clamp(value, min, max) {
    value = Number(value);
    return Number.isFinite(value) ? Math.max(min, Math.min(max, Math.round(value))) : min;
  }
  w.POT7NativeGestureBridge = {
    isNative: !!nativeApi,
    getVolumePercent: function () {
      try { return nativeApi ? clamp(nativeApi.getVolumePercent(), 0, 100) : 100; } catch (_) { return 100; }
    },
    setVolumePercent: function (value) {
      try { if (nativeApi) nativeApi.setVolumePercent(clamp(value, 0, 100)); } catch (_) {}
    },
    getBrightnessPercent: function () {
      try { return nativeApi ? clamp(nativeApi.getBrightnessPercent(), 1, 100) : 50; } catch (_) { return 50; }
    },
    setBrightnessPercent: function (value) {
      try { if (nativeApi) nativeApi.setBrightnessPercent(clamp(value, 1, 100)); } catch (_) {}
    }
  };
})(window);
