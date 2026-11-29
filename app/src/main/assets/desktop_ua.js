/*
 * relic: JS からも PC (Windows) に見えるようにする補助スクリプト
 * User-Agent 文字列自体は GameActivity で PC 版に差し替え済み。
 * こちらは navigator.userAgentData / navigator.platform を合わせる。
 */
(function () {
  'use strict';
  try {
    var uad = navigator.userAgentData;
    if (uad) {
      var brands = uad.brands;
      var fake = {
        brands: brands,
        mobile: false,
        platform: 'Windows',
        getHighEntropyValues: function (hints) {
          return uad.getHighEntropyValues(hints).then(function (v) {
            v.mobile = false;
            v.platform = 'Windows';
            if ('platformVersion' in v) v.platformVersion = '15.0.0';
            if ('model' in v) v.model = '';
            return v;
          });
        },
        toJSON: function () { return { brands: brands, mobile: false, platform: 'Windows' }; }
      };
      Object.defineProperty(Navigator.prototype, 'userAgentData', {
        get: function () { return fake; }, configurable: true
      });
    }
    Object.defineProperty(Navigator.prototype, 'platform', {
      get: function () { return 'Win32'; }, configurable: true
    });
  } catch (e) {
    console.warn('[relic] ua patch failed', e);
  }
})();
