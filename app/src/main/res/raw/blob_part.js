// One part of a file blob_read.js is reading, for Downloads.nextPart. Called as (id, from, n), it gives {s:'busy'}
// while the page still reads, {s:'big'}, {s:'fail'} or {s:'gone'} when there is nothing to take, or {s:'ok', t: type,
// n: length of the whole base64 text, p: n characters of it from `from`}. The page's copy goes with the last part,
// or at once when from is -1 (the user said no).
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(id,from,n){var box=window.__sbBlob||{},e=box[id];if(from<0||(e&&e.s!=='ok'&&e.s!=='busy'))delete box[id];if(from<0)return null;if(!e)return {s:'gone'};if(e.s!=='ok')return {s:e.s};var p=e.d.substr(from,n);if(from+n>=e.d.length)delete box[id];return {s:'ok',t:e.t,n:e.d.length,p:p};})
