// Asked on each finger-down at the top of a page: is the page, or a box scrolling under the finger, scrolled
// down? Sites that scroll inside a div keep getScrollY() at 0. It goes in at document start with ad_clean,
// so a touch only has to call it.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(){var D=document;Object.defineProperty(window,'__sbTop',{value:function(x,y){for(var e=D.elementFromPoint(x,y);e;e=e.parentElement)if(e.scrollTop>0)return false;var s=D.scrollingElement;return !s||s.scrollTop<=0;}});})();
