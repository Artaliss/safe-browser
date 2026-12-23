// YouTube serves its video ads from the same hosts as the videos, so host blocking can't catch them:
// jump each ad to its end (muted), press skip / close buttons, and unmute once the real video is back.
// The check stops while the page is hidden (a tab the user left, or the app in the background).
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(){if(window.__sbAd)return;window.__sbAd=1;var D=document,m=0,T=0;function tick(){var v=D.querySelector('video'),ad=D.querySelector('.ad-showing,.ad-interrupting');if(ad&&v){if(!v.muted){v.muted=true;m=1;}if(isFinite(v.duration))v.currentTime=v.duration;}else if(m&&v){v.muted=false;m=0;}D.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-overlay-close-button').forEach(function(b){b.click();});}function run(){if(D.hidden){clearInterval(T);T=0;}else if(!T)T=setInterval(tick,500);}D.addEventListener('visibilitychange',run);run();})()
