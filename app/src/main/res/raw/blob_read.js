// Starts reading a blob: URL the page made, for Downloads.readBlob. Called as (url, id, max). It fetches the file
// into window.__sbBlob[id] as base64, or marks it "big" when it has more than max bytes, or "fail". blob_part.js
// hands it over in parts. A file the app stopped waiting for (id gone from the box) is not kept.
// Scripts.java drops these comment lines and sends the rest to the page unchanged.
(function(u,id,max){var box=window.__sbBlob||(window.__sbBlob={});function put(v){if(id in box)box[id]=v;}box[id]={s:'busy'};fetch(u).then(function(r){return r.blob();}).then(function(b){if(b.size>max){put({s:'big'});return;}var f=new FileReader();f.onload=function(){var t=String(f.result);put({s:'ok',t:b.type,d:t.slice(t.indexOf(',')+1)});};f.onerror=function(){put({s:'fail'});};f.readAsDataURL(b);}).catch(function(){put({s:'fail'});});return 1;})
