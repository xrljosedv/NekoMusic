(function () {
    const hasNative = typeof window.NekoNative !== "undefined";
    const pendingCallbacks = {};
    let cbSeq = 0;

    window.__nekoResolve = function (id, payloadStr) {
        const fn = pendingCallbacks[id];
        if (!fn) return;
        delete pendingCallbacks[id];
        try {
            fn(JSON.parse(payloadStr));
        } catch (_) {
            fn(null);
        }
    };

    function callNativeAsync(method, ...args) {
        return new Promise((resolve) => {
            if (!hasNative) {
                resolve(null);
                return;
            }
            const id = "cb_" + (++cbSeq);
            pendingCallbacks[id] = resolve;
            try {
                window.NekoNative[method](...args, id);
            } catch (_) {
                delete pendingCallbacks[id];
                resolve(null);
            }
        });
    }

    const THEMES = [
        { id: "silver-purple", name: "Plateado Morado", swatch: "linear-gradient(135deg,#f8fafc,#a855f7,#7c3aed)" },
        { id: "cyber-violet", name: "Cyber Violeta", swatch: "linear-gradient(135deg,#f5d0fe,#d946ef,#6d28d9)" },
        { id: "lunar-silver", name: "Plata Lunar", swatch: "linear-gradient(135deg,#ffffff,#cbd5e1,#64748b)" },
        { id: "cosmic-pink", name: "Rosa Cósmico", swatch: "linear-gradient(135deg,#ffe4e6,#f472b6,#a855f7)" },
        { id: "emerald-obsidian", name: "Obsidiana Neón", swatch: "linear-gradient(135deg,#e2e8f0,#10b981,#6366f1)" },
        { id: "star-gold", name: "Oro Estelar", swatch: "linear-gradient(135deg,#fef3c7,#c084fc,#f59e0b)" }
    ];

    const QUICK_MIXES = [
        { title: "Phonk Nocturno", query: "Phonk Drift" },
        { title: "Rock en Español", query: "Rock en español 80s 90s" },
        { title: "Música Motivacional", query: "Epic Workout Motivational" },
        { title: "Son las 2 de la mañana", query: "Kevin Kaarl" },
        { title: "Soda Stereo & Clásicos", query: "Enanitos Verdes" },
        { title: "Pop Latino 2026", query: "Pablo Alboran" },
        { title: "Anime & Synthwave", query: "Anime Opening Rock" },
        { title: "Éxitos Globales", query: "Top Global Hits" }
    ];

    const state = {
        user: null,
        settings: { theme: "silver-purple", glassOpacity: 42, bgBlur: 14, bgDim: 38, customBg: "", customApiUrl: "", eqPreset: "normal" },
        favorites: [],
        savedAlbums: [],
        playlists: [],
        history: [],
        homeFeed: { trending: [], albums: [], artists: [], rock: [], latin: [], phonk: [] },
        homeFilter: "all",
        searchData: { tracks: [], albums: [], artists: [] },
        searchFilter: "all",
        activeTab: "home",
        navStack: [],
        currentAlbum: null,
        currentArtist: null,
        libTab: "favorites",
        queue: [],
        currentTrack: null,
        isPlaying: false,
        isBuffering: false,
        positionMs: 0,
        durationMs: 0,
        shuffle: false,
        repeatMode: 0,
        speed: 1.0,
        eqPreset: "normal",
        sleepMinutesLeft: 0,
        lyricsTrackId: "",
        parsedLyrics: [],
        plainLyrics: "",
        lyricsOpen: false,
        isSeeking: false
    };

    const $ = (id) => document.getElementById(id);

    function toast(msg) {
        const el = $("toast");
        el.textContent = msg;
        el.classList.remove("hidden");
        clearTimeout(toast._t);
        toast._t = setTimeout(() => el.classList.add("hidden"), 2300);
    }

    function fmtTime(ms) {
        const totalSec = Math.max(0, Math.floor((ms || 0) / 1000));
        const m = Math.floor(totalSec / 60);
        const s = totalSec % 60;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }

    function fmtSec(sec) {
        return fmtTime((sec || 0) * 1000);
    }

    function fmtFans(n) {
        const num = Number(n || 0);
        if (num >= 1000000) return (num / 1000000).toFixed(1) + "M oyentes";
        if (num >= 1000) return Math.round(num / 1000) + "K oyentes";
        return num > 0 ? num + " oyentes" : "Artista NekoMusic";
    }

    function escapeHtml(str) {
        return String(str || "")
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function applySettings() {
        const s = state.settings;
        document.body.setAttribute("data-theme", s.theme || "silver-purple");
        document.documentElement.style.setProperty("--glass-alpha", ((s.glassOpacity ?? 42) / 100).toFixed(2));
        document.documentElement.style.setProperty("--glass-blur", (s.bgBlur ?? 14) + "px");
        document.documentElement.style.setProperty("--bg-dim", ((s.bgDim ?? 38) / 100).toFixed(2));

        const bgUrl = s.customBg ? `url("${s.customBg}")` : 'url("bg_default.jpg")';
        $("bg-layer").style.backgroundImage = bgUrl;
        $("bg-mini-preview").style.backgroundImage = bgUrl;

        $("range-glass").value = s.glassOpacity ?? 42;
        $("val-glass").textContent = (s.glassOpacity ?? 42) + "%";
        $("range-blur").value = s.bgBlur ?? 14;
        $("val-blur").textContent = (s.bgBlur ?? 14) + "px";
        $("range-dim").value = s.bgDim ?? 38;
        $("val-dim").textContent = (s.bgDim ?? 38) + "%";
        $("custom-api-input").value = s.customApiUrl || "";

        renderThemesGrid();
        syncAudioProHighlight();
    }

    function persistSettings() {
        if (hasNative) window.NekoNative.saveSettings(JSON.stringify(state.settings));
    }

    function persistLibrary() {
        if (!hasNative) return;
        window.NekoNative.saveFavorites(JSON.stringify(state.favorites));
        window.NekoNative.saveSavedAlbums(JSON.stringify(state.savedAlbums));
        window.NekoNative.savePlaylists(JSON.stringify(state.playlists));
        window.NekoNative.saveHistory(JSON.stringify(state.history));
    }

    window.onCustomBackgroundReady = function (url) {
        state.settings.customBg = url || "";
        applySettings();
        persistSettings();
        toast(url ? "Imagen de fondo actualizada" : "Fondo original restaurado");
    };

    function renderProfile() {
        const u = state.user;
        if (!u) return;
        const avatar = u.avatar && u.avatar.startsWith("http") ? u.avatar : "nekomusic_logo.png";
        $("top-avatar-img").src = avatar;
        $("profile-avatar").src = avatar;
        $("profile-name").textContent = u.name || "Usuario Neko";
        $("profile-email").textContent = u.email || "sesion@nekomusic.app";
        $("profile-bio").textContent = u.bio || "Escuchando música en NekoMusic";
        const providerLabel = u.provider === "github"
            ? "GITHUB • @" + (u.githubUser || u.name)
            : u.provider === "email"
                ? "CUENTA CORREO"
                : "SESIÓN RÁPIDA";
        $("profile-badge").textContent = providerLabel;
        $("stat-favs").textContent = state.favorites.length;
        $("stat-albums").textContent = state.savedAlbums.length;
        $("stat-pl").textContent = state.playlists.length;
    }

    function showAuthOrApp() {
        if (state.user) {
            $("auth-screen").classList.add("hidden");
            $("app-shell").classList.remove("hidden");
            renderProfile();
            loadHome();
        } else {
            $("app-shell").classList.add("hidden");
            $("auth-screen").classList.remove("hidden");
        }
    }

    async function loadHome() {
        renderQuickGrid();
        const feed = await callNativeAsync("loadHomeFeed");
        if (feed) {
            state.homeFeed = {
                trending: feed.trending || [],
                albums: feed.albums || [],
                artists: feed.artists || [],
                rock: feed.rock || [],
                latin: feed.latin || [],
                phonk: feed.phonk || []
            };
        }
        renderQuickGrid();
        renderHomeSections();
    }

    function renderQuickGrid() {
        const pool = [
            ...(state.homeFeed.phonk || []),
            ...(state.homeFeed.rock || []),
            ...(state.homeFeed.latin || []),
            ...(state.homeFeed.trending || [])
        ];
        const html = QUICK_MIXES.map((mix, idx) => {
            const thumb = pool[idx]?.coverSmall || pool[idx]?.cover || "nekomusic_logo.png";
            return `
                <button class="glass-btn quick-tile" data-mix-query="${escapeHtml(mix.query)}">
                    <img src="${escapeHtml(thumb)}" alt="" loading="lazy" />
                    <span>${escapeHtml(mix.title)}</span>
                </button>
            `;
        }).join("");
        $("quick-grid").innerHTML = html;
        $("quick-grid").querySelectorAll(".quick-tile").forEach((btn) => {
            btn.addEventListener("click", () => {
                const q = btn.getAttribute("data-mix-query");
                switchTab("search");
                $("search-input").value = q;
                runSearch(q);
            });
        });
    }

    function renderAlbumCardsHtml(albums, prefix) {
        return albums.map((alb, idx) => `
            <div class="glass-card album-card" data-alb-prefix="${prefix}" data-alb-idx="${idx}">
                <img src="${escapeHtml(alb.cover || alb.coverSmall || 'nekomusic_logo.png')}" alt="" loading="lazy" />
                <div class="album-card-title">${escapeHtml(alb.title)}</div>
                <div class="album-card-sub">${escapeHtml(alb.artist)}${alb.year ? " • " + escapeHtml(alb.year) : ""}</div>
            </div>
        `).join("");
    }

    function renderArtistCardsHtml(artists, prefix) {
        return artists.map((ar, idx) => `
            <div class="glass-card artist-card" data-art-prefix="${prefix}" data-art-idx="${idx}">
                <img src="${escapeHtml(ar.pictureSmall || ar.picture || 'nekomusic_logo.png')}" alt="" loading="lazy" />
                <div class="album-card-title">${escapeHtml(ar.name)}</div>
                <div class="album-card-sub">${escapeHtml(fmtFans(ar.fans))}</div>
            </div>
        `).join("");
    }

    function renderHomeSections() {
        const f = state.homeFilter;
        const container = $("home-sections");
        let html = "";

        if ((f === "all" || f === "albums") && state.homeFeed.albums.length) {
            html += `
                <div class="section-block">
                    <h2 class="section-title">Álbumes Destacados</h2>
                    <div class="${f === "albums" ? "album-grid" : "carousel-row"}">
                        ${renderAlbumCardsHtml(state.homeFeed.albums, "home_alb")}
                    </div>
                </div>
            `;
        }

        if (f === "all" && state.homeFeed.artists.length) {
            html += `
                <div class="section-block">
                    <h2 class="section-title">Artistas Populares</h2>
                    <div class="carousel-row">
                        ${renderArtistCardsHtml(state.homeFeed.artists, "home_art")}
                    </div>
                </div>
            `;
        }

        const trackBlocks = [];
        if (f === "all" || f === "trending") {
            trackBlocks.push({ title: "Éxitos y Tendencias", items: state.homeFeed.trending });
        }
        if (f === "all" || f === "rock") {
            trackBlocks.push({ title: "Rock & Clásicos en Español", items: state.homeFeed.rock });
        }
        if (f === "all" || f === "latin") {
            trackBlocks.push({ title: "Pop Latino y Recomendados", items: state.homeFeed.latin });
        }
        if (f === "all" || f === "phonk") {
            trackBlocks.push({ title: "Noche, Phonk & Electrónica", items: state.homeFeed.phonk });
        }

        html += trackBlocks.map((b, bi) => {
            if (!b.items || b.items.length === 0) return "";
            const cards = b.items.map((t, idx) => `
                <div class="glass-card album-card home-track-card" data-block="${bi}" data-idx="${idx}">
                    <img src="${escapeHtml(t.cover || t.coverSmall || 'nekomusic_logo.png')}" alt="" loading="lazy" />
                    <div class="album-card-title">${escapeHtml(t.title)}</div>
                    <div class="album-card-sub">${escapeHtml(t.artist)}</div>
                </div>
            `).join("");
            return `
                <div class="section-block">
                    <h2 class="section-title">${escapeHtml(b.title)}</h2>
                    <div class="carousel-row">${cards}</div>
                </div>
            `;
        }).join("");

        container.innerHTML = html;

        container.querySelectorAll('[data-alb-prefix="home_alb"]').forEach((el) => {
            el.addEventListener("click", () => {
                const alb = state.homeFeed.albums[Number(el.getAttribute("data-alb-idx"))];
                if (alb) openAlbumView(alb);
            });
        });

        container.querySelectorAll('[data-art-prefix="home_art"]').forEach((el) => {
            el.addEventListener("click", () => {
                const ar = state.homeFeed.artists[Number(el.getAttribute("data-art-idx"))];
                if (ar) openArtistView(ar.id, ar.name);
            });
        });

        container.querySelectorAll(".home-track-card").forEach((card) => {
            card.addEventListener("click", () => {
                const bi = Number(card.getAttribute("data-block"));
                const idx = Number(card.getAttribute("data-idx"));
                const list = trackBlocks[bi]?.items || [];
                if (list[idx]) startPlayback(list[idx], list, idx);
            });
        });
    }

    async function openAlbumView(albumStub) {
        if (!albumStub || !albumStub.id) {
            toast("Álbum no disponible");
            return;
        }
        pushDetailView("album");
        $("album-detail-content").innerHTML = `<div class="empty-state">Cargando canciones del álbum...</div>`;
        const detail = await callNativeAsync("getAlbumDetail", albumStub.id);
        if (!detail || !detail.ok) {
            $("album-detail-content").innerHTML = `<div class="empty-state">No se pudo cargar este álbum. Intenta de nuevo.</div>`;
            return;
        }
        state.currentAlbum = detail;
        syncAlbumSaveButton();

        const tracks = detail.tracks || [];
        const totalMin = Math.max(1, Math.round((detail.durationSec || tracks.reduce((a, x) => a + (x.durationSec || 0), 0)) / 60));
        $("album-detail-content").innerHTML = `
            <div class="glass-card hero-detail-card">
                <img class="hero-cover-big" src="${escapeHtml(detail.cover || albumStub.cover || 'nekomusic_logo.png')}" alt="" />
                <span class="badge-pill">ÁLBUM COMPLETO</span>
                <h2 class="hero-title" style="margin-top:8px">${escapeHtml(detail.title)}</h2>
                <p class="hero-sub clickable-text" id="album-open-artist">${escapeHtml(detail.artist)}</p>
                <p class="hero-sub" style="font-size:12px">${escapeHtml([detail.year, detail.genre, tracks.length + " canciones", totalMin + " min"].filter(Boolean).join(" • "))}</p>
                <div class="hero-actions">
                    <button id="btn-play-album" class="glass-btn primary-btn">▶ Reproducir</button>
                    <button id="btn-shuffle-album" class="glass-btn">⇄ Aleatorio</button>
                </div>
            </div>
            <div id="album-tracks-list" class="track-list"></div>
        `;
        renderTrackList($("album-tracks-list"), tracks, true);

        $("album-open-artist").onclick = () => openArtistView(detail.artistId || "", detail.artist);
        $("btn-play-album").onclick = () => {
            if (tracks.length) {
                if (hasNative) window.NekoNative.setShuffle(false);
                startPlayback(tracks[0], tracks, 0);
            }
        };
        $("btn-shuffle-album").onclick = () => {
            if (tracks.length) {
                const ridx = Math.floor(Math.random() * tracks.length);
                if (hasNative) window.NekoNative.setShuffle(true);
                startPlayback(tracks[ridx], tracks, ridx);
            }
        };
    }

    async function openArtistView(artistId, artistName) {
        pushDetailView("artist");
        $("artist-detail-content").innerHTML = `<div class="empty-state">Cargando perfil de ${escapeHtml(artistName || "artista")}...</div>`;
        const detail = await callNativeAsync("getArtistDetail", artistId || "", artistName || "");
        if (!detail || !detail.ok) {
            $("artist-detail-content").innerHTML = `<div class="empty-state">No se encontró información completa de este artista.</div>`;
            return;
        }
        state.currentArtist = detail;
        const tracks = detail.tracks || [];
        const albums = detail.albums || [];

        $("artist-detail-content").innerHTML = `
            <div class="glass-card hero-detail-card">
                <img class="hero-cover-big round" src="${escapeHtml(detail.picture || 'nekomusic_logo.png')}" alt="" />
                <span class="badge-pill">ARTISTA VERIFICADO</span>
                <h2 class="hero-title" style="margin-top:8px">${escapeHtml(detail.name)}</h2>
                <p class="hero-sub">${escapeHtml(fmtFans(detail.fans))} • ${albums.length} álbumes</p>
                <div class="hero-actions">
                    <button id="btn-play-artist" class="glass-btn primary-btn">▶ Populares</button>
                    <button id="btn-shuffle-artist" class="glass-btn">⇄ Mix Artista</button>
                </div>
            </div>
            ${albums.length ? `
                <div class="section-block">
                    <h2 class="section-title">Discografía y Álbumes</h2>
                    <div class="carousel-row">${renderAlbumCardsHtml(albums, "artist_alb")}</div>
                </div>
            ` : ""}
            <div class="section-block">
                <h2 class="section-title">Canciones Populares</h2>
                <div id="artist-tracks-list" class="track-list"></div>
            </div>
        `;

        renderTrackList($("artist-tracks-list"), tracks, true);
        $("artist-detail-content").querySelectorAll('[data-alb-prefix="artist_alb"]').forEach((el) => {
            el.addEventListener("click", () => {
                const alb = albums[Number(el.getAttribute("data-alb-idx"))];
                if (alb) openAlbumView(alb);
            });
        });

        $("btn-play-artist").onclick = () => {
            if (tracks.length) startPlayback(tracks[0], tracks, 0);
        };
        $("btn-shuffle-artist").onclick = () => {
            if (tracks.length) {
                const ridx = Math.floor(Math.random() * tracks.length);
                if (hasNative) window.NekoNative.setShuffle(true);
                startPlayback(tracks[ridx], tracks, ridx);
            }
        };
    }

    function pushDetailView(viewName) {
        if (state.activeTab !== viewName) {
            state.navStack.push(state.activeTab);
        }
        state.activeTab = viewName;
        document.querySelectorAll(".view").forEach((v) => v.classList.remove("active"));
        $("view-" + viewName).classList.add("active");
        $("main-content").scrollTop = 0;
    }

    function popDetailView() {
        const prev = state.navStack.pop() || "home";
        switchTab(prev, true);
    }

    function isSavedAlbum(albumId) {
        return state.savedAlbums.some((a) => a.id === albumId);
    }

    function syncAlbumSaveButton() {
        const saved = state.currentAlbum ? isSavedAlbum(state.currentAlbum.id) : false;
        $("album-save-btn").textContent = saved ? "♥" : "♡";
        $("album-save-btn").style.color = saved ? "#e879f9" : "#fff";
    }

    function toggleSaveCurrentAlbum() {
        const alb = state.currentAlbum;
        if (!alb) return;
        const idx = state.savedAlbums.findIndex((a) => a.id === alb.id);
        if (idx >= 0) {
            state.savedAlbums.splice(idx, 1);
            toast("Álbum quitado de Biblioteca");
        } else {
            state.savedAlbums.unshift({
                id: alb.id,
                title: alb.title,
                artist: alb.artist,
                artistId: alb.artistId || "",
                cover: alb.cover,
                coverSmall: alb.cover,
                year: alb.year || "",
                trackCount: alb.trackCount || 0
            });
            toast("Álbum guardado en Biblioteca");
        }
        persistLibrary();
        renderProfile();
        syncAlbumSaveButton();
    }

    function isFavorite(trackId) {
        return state.favorites.some((t) => t.id === trackId);
    }

    function toggleFavorite(track) {
        if (!track) return;
        const idx = state.favorites.findIndex((t) => t.id === track.id);
        if (idx >= 0) {
            state.favorites.splice(idx, 1);
            toast("Quitada de Me gusta");
        } else {
            state.favorites.unshift(track);
            toast("Guardada en Me gusta");
        }
        persistLibrary();
        renderProfile();
        syncFavoriteButtons();
        if (state.activeTab === "library") renderLibrary();
    }

    function syncFavoriteButtons() {
        const fav = state.currentTrack ? isFavorite(state.currentTrack.id) : false;
        $("mini-fav").textContent = fav ? "♥" : "♡";
        $("fp-fav-btn").textContent = fav ? "♥" : "♡";
        $("mini-fav").style.color = fav ? "#e879f9" : "#fff";
        $("fp-fav-btn").style.color = fav ? "#e879f9" : "#fff";
    }

    function renderTrackList(container, tracks, numbered) {
        if (!tracks || tracks.length === 0) {
            container.innerHTML = `<div class="empty-state">No hay canciones para mostrar todavía.</div>`;
            return;
        }
        container.innerHTML = tracks.map((t, idx) => {
            const playing = state.currentTrack && state.currentTrack.id === t.id;
            const fav = isFavorite(t.id);
            const metaParts = [t.album, t.year, fmtSec(t.durationSec), t.quality].filter(Boolean);
            return `
                <div class="glass-card track-item ${playing ? "playing-now" : ""}" data-idx="${idx}">
                    ${numbered ? `<div class="track-num">${idx + 1}</div>` : ""}
                    <img class="track-cover" src="${escapeHtml(t.coverSmall || t.cover || 'nekomusic_logo.png')}" alt="" loading="lazy" />
                    <div class="track-info">
                        <div class="track-title">${escapeHtml(t.title)}</div>
                        <div class="track-sub">${escapeHtml(t.artist)}</div>
                        <div class="track-meta-line">${escapeHtml(metaParts.join(" • "))}</div>
                    </div>
                    <div class="track-actions">
                        <button class="icon-btn fav-row-btn" data-idx="${idx}" style="color:${fav ? '#e879f9' : '#fff'}">${fav ? "♥" : "♡"}</button>
                        <button class="icon-btn info-row-btn" data-idx="${idx}">⋮</button>
                    </div>
                </div>
            `;
        }).join("");

        container.querySelectorAll(".track-item").forEach((row) => {
            row.addEventListener("click", (e) => {
                if (e.target.closest(".fav-row-btn") || e.target.closest(".info-row-btn")) return;
                const idx = Number(row.getAttribute("data-idx"));
                startPlayback(tracks[idx], tracks, idx);
            });
        });

        container.querySelectorAll(".fav-row-btn").forEach((btn) => {
            btn.addEventListener("click", (e) => {
                e.stopPropagation();
                const idx = Number(btn.getAttribute("data-idx"));
                toggleFavorite(tracks[idx]);
                renderTrackList(container, tracks, numbered);
            });
        });

        container.querySelectorAll(".info-row-btn").forEach((btn) => {
            btn.addEventListener("click", (e) => {
                e.stopPropagation();
                const idx = Number(btn.getAttribute("data-idx"));
                openTrackInfoModal(tracks[idx]);
            });
        });
    }

    let searchTimer = null;
    async function runSearch(rawQuery) {
        const q = (rawQuery || "").trim();
        $("search-clear").classList.toggle("hidden", !q);
        if (!q) {
            state.searchData = { tracks: [], albums: [], artists: [] };
            $("search-status").textContent = "Busca canciones, álbumes completos o artistas en NekoMusic.";
            $("search-results").innerHTML = "";
            return;
        }
        $("search-status").textContent = `Buscando "${q}" en álbumes, artistas y canciones...`;
        const res = await callNativeAsync("searchAll", q);
        state.searchData = {
            tracks: (res && Array.isArray(res.tracks)) ? res.tracks : [],
            albums: (res && Array.isArray(res.albums)) ? res.albums : [],
            artists: (res && Array.isArray(res.artists)) ? res.artists : []
        };
        const total = state.searchData.tracks.length + state.searchData.albums.length + state.searchData.artists.length;
        $("search-status").textContent = total > 0
            ? `${state.searchData.tracks.length} canciones • ${state.searchData.albums.length} álbumes • ${state.searchData.artists.length} artistas`
            : "No se encontraron resultados para esa búsqueda.";
        renderSearchResults();
    }

    function renderSearchResults() {
        const box = $("search-results");
        const { tracks, albums, artists } = state.searchData;
        const sf = state.searchFilter;

        if (!tracks.length && !albums.length && !artists.length) {
            box.innerHTML = "";
            return;
        }

        if (sf === "tracks") {
            box.innerHTML = `<div id="search-tracks-only" class="track-list"></div>`;
            renderTrackList($("search-tracks-only"), tracks, false);
            return;
        }

        if (sf === "albums") {
            if (!albums.length) {
                box.innerHTML = `<div class="empty-state">No se encontraron álbumes para esta búsqueda.</div>`;
                return;
            }
            box.innerHTML = `<div class="album-grid">${renderAlbumCardsHtml(albums, "search_alb")}</div>`;
            bindSearchAlbumAndArtistClicks(box, albums, artists);
            return;
        }

        if (sf === "artists") {
            if (!artists.length) {
                box.innerHTML = `<div class="empty-state">No se encontraron artistas para esta búsqueda.</div>`;
                return;
            }
            box.innerHTML = `<div class="artist-grid">${renderArtistCardsHtml(artists, "search_art")}</div>`;
            bindSearchAlbumAndArtistClicks(box, albums, artists);
            return;
        }

        let html = "";

        if (artists.length > 0) {
            const topArt = artists[0];
            html += `
                <div class="glass-card top-result-card is-artist" id="top-result-click">
                    <img src="${escapeHtml(topArt.pictureSmall || topArt.picture || 'nekomusic_logo.png')}" alt="" />
                    <div style="min-width:0;flex:1">
                        <span class="badge-pill">RESULTADO PRINCIPAL • ARTISTA</span>
                        <h3 style="margin-top:6px;font-size:18px">${escapeHtml(topArt.name)}</h3>
                        <p style="font-size:12.5px;color:var(--text-sub)">${escapeHtml(fmtFans(topArt.fans))} • Ver álbumes y éxitos</p>
                    </div>
                </div>
            `;
        } else if (albums.length > 0) {
            const topAlb = albums[0];
            html += `
                <div class="glass-card top-result-card" id="top-result-click">
                    <img src="${escapeHtml(topAlb.coverSmall || topAlb.cover || 'nekomusic_logo.png')}" alt="" />
                    <div style="min-width:0;flex:1">
                        <span class="badge-pill">RESULTADO PRINCIPAL • ÁLBUM</span>
                        <h3 style="margin-top:6px;font-size:17px">${escapeHtml(topAlb.title)}</h3>
                        <p style="font-size:12.5px;color:var(--text-sub)">${escapeHtml(topAlb.artist)}</p>
                    </div>
                </div>
            `;
        }

        if (albums.length > 0) {
            html += `
                <div class="section-block">
                    <h2 class="section-title">Álbumes</h2>
                    <div class="carousel-row">${renderAlbumCardsHtml(albums, "search_alb")}</div>
                </div>
            `;
        }

        if (artists.length > 0) {
            html += `
                <div class="section-block">
                    <h2 class="section-title">Artistas</h2>
                    <div class="carousel-row">${renderArtistCardsHtml(artists, "search_art")}</div>
                </div>
            `;
        }

        if (tracks.length > 0) {
            html += `
                <div class="section-block">
                    <h2 class="section-title">Canciones</h2>
                    <div id="search-tracks-mixed" class="track-list"></div>
                </div>
            `;
        }

        box.innerHTML = html;

        const topBtn = $("top-result-click");
        if (topBtn) {
            topBtn.onclick = () => {
                if (artists.length > 0) {
                    openArtistView(artists[0].id, artists[0].name);
                } else if (albums.length > 0) {
                    openAlbumView(albums[0]);
                }
            };
        }

        bindSearchAlbumAndArtistClicks(box, albums, artists);
        if (tracks.length > 0) {
            renderTrackList($("search-tracks-mixed"), tracks, false);
        }
    }

    function bindSearchAlbumAndArtistClicks(box, albums, artists) {
        box.querySelectorAll('[data-alb-prefix="search_alb"]').forEach((el) => {
            el.addEventListener("click", () => {
                const alb = albums[Number(el.getAttribute("data-alb-idx"))];
                if (alb) openAlbumView(alb);
            });
        });
        box.querySelectorAll('[data-art-prefix="search_art"]').forEach((el) => {
            el.addEventListener("click", () => {
                const ar = artists[Number(el.getAttribute("data-art-idx"))];
                if (ar) openArtistView(ar.id, ar.name);
            });
        });
    }

    function startPlayback(track, queueList, index) {
        if (!track) return;
        state.currentTrack = track;
        state.queue = Array.isArray(queueList) && queueList.length ? queueList : [track];
        state.lyricsTrackId = "";
        state.parsedLyrics = [];
        state.plainLyrics = "";

        state.history = [track, ...state.history.filter((x) => x.id !== track.id)].slice(0, 45);
        persistLibrary();
        renderProfile();
        updatePlayerUI();

        if (hasNative) {
            window.NekoNative.playTrack(
                JSON.stringify(track),
                JSON.stringify(state.queue),
                index
            );
        }
        if (state.lyricsOpen) {
            loadLyricsForCurrent();
        }
    }

    window.onPlayerStateUpdate = function (jsonStr) {
        try {
            const st = JSON.parse(jsonStr);
            state.isPlaying = !!st.isPlaying;
            state.isBuffering = !!st.isBuffering;
            state.positionMs = st.positionMs || 0;
            state.durationMs = st.durationMs || 0;
            state.shuffle = !!st.shuffle;
            state.repeatMode = st.repeatMode || 0;
            state.speed = st.speed || 1.0;
            state.eqPreset = st.eqPreset || "normal";
            state.sleepMinutesLeft = st.sleepMinutesLeft || 0;
            if (st.track && st.track.id) {
                const changed = !state.currentTrack || state.currentTrack.id !== st.track.id;
                state.currentTrack = st.track;
                if (changed && state.lyricsOpen) {
                    state.lyricsTrackId = "";
                    loadLyricsForCurrent();
                }
            }
            updatePlayerUI();
            syncActiveLyricLine();
        } catch (_) {
        }
    };

    function updatePlayerUI() {
        const t = state.currentTrack;
        if (!t) return;
        $("mini-player").classList.remove("hidden");
        const cover = t.cover || t.coverSmall || "nekomusic_logo.png";

        $("mini-cover").src = t.coverSmall || cover;
        $("mini-title").textContent = t.title || "Sin título";
        $("mini-artist").textContent = state.isBuffering ? "Cargando audio Hi-Fi..." : (t.artist || "NekoMusic");

        $("fp-cover").src = cover;
        $("fp-title").textContent = t.title || "Sin título";
        $("fp-artist").textContent = t.artist || "NekoMusic";
        $("fp-album-top").textContent = t.album || "Catálogo NekoMusic";
        $("fp-quality").textContent = t.quality || "Hi-Fi Audio";
        $("fp-genre").textContent = t.genre || "Música";
        $("fp-year").textContent = t.year || "2026";

        if (state.sleepMinutesLeft > 0) {
            $("fp-sleep-badge").textContent = "⏱ " + state.sleepMinutesLeft + "m";
            $("fp-sleep-badge").classList.remove("hidden");
        } else {
            $("fp-sleep-badge").classList.add("hidden");
        }

        const playIcon = state.isBuffering ? "…" : (state.isPlaying ? "❚❚" : "▶");
        $("mini-play").textContent = playIcon;
        $("fp-play").textContent = playIcon;

        const dur = state.durationMs > 0 ? state.durationMs : ((t.durationSec || 0) * 1000);
        const pct = dur > 0 ? Math.min(100, (state.positionMs / dur) * 100) : 0;
        $("mini-progress-fill").style.width = pct + "%";

        if (!state.isSeeking) {
            $("fp-seek").value = Math.round(pct * 10);
        }
        $("fp-cur-time").textContent = fmtTime(state.positionMs);
        $("fp-tot-time").textContent = fmtTime(dur);

        $("fp-shuffle").classList.toggle("active-ctrl", state.shuffle);
        $("fp-repeat").classList.toggle("active-ctrl", state.repeatMode > 0);
        $("fp-repeat").textContent = state.repeatMode === 2 ? "↻1" : "↻";

        syncFavoriteButtons();
        syncAudioProHighlight();
    }

    function syncAudioProHighlight() {
        $("eq-grid").querySelectorAll("button").forEach((b) => {
            b.classList.toggle("active-preset", b.getAttribute("data-eq") === (state.eqPreset || "normal"));
        });
        $("speed-grid").querySelectorAll("button").forEach((b) => {
            b.classList.toggle("active-preset", Math.abs(Number(b.getAttribute("data-speed")) - (state.speed || 1)) < 0.05);
        });
    }

    function parseLrc(lrcText) {
        const lines = [];
        const regex = /\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]\s*(.*)/;
        String(lrcText || "").split(/\r?\n/).forEach((raw) => {
            const m = raw.match(regex);
            if (!m) return;
            const min = parseInt(m[1], 10);
            const sec = parseInt(m[2], 10);
            const frac = m[3] ? parseInt(m[3].padEnd(3, "0").slice(0, 3), 10) : 0;
            const text = (m[4] || "").trim();
            if (text) {
                lines.push({ timeMs: (min * 60 + sec) * 1000 + frac, text });
            }
        });
        return lines;
    }

    async function loadLyricsForCurrent() {
        const t = state.currentTrack;
        if (!t) return;
        if (state.lyricsTrackId === t.id && (state.parsedLyrics.length || state.plainLyrics)) {
            renderLyricsView();
            return;
        }
        $("lyrics-content").innerHTML = `<div class="empty-state">Buscando letra sincronizada...</div>`;
        const res = await callNativeAsync("getLyrics", t.title || "", t.artist || "", t.album || "", t.durationSec || 0);
        state.lyricsTrackId = t.id;
        state.parsedLyrics = [];
        state.plainLyrics = "";

        if (res && res.found) {
            if (res.synced) {
                state.parsedLyrics = parseLrc(res.synced);
            }
            if (!state.parsedLyrics.length && res.plain) {
                state.plainLyrics = res.plain;
            }
        }
        renderLyricsView();
    }

    function renderLyricsView() {
        const box = $("lyrics-content");
        if (state.parsedLyrics.length > 0) {
            box.innerHTML = state.parsedLyrics.map((l, idx) => `
                <div class="lyric-line" data-lidx="${idx}" data-ms="${l.timeMs}">${escapeHtml(l.text)}</div>
            `).join("");
            box.querySelectorAll(".lyric-line").forEach((el) => {
                el.addEventListener("click", () => {
                    const ms = Number(el.getAttribute("data-ms"));
                    if (hasNative) window.NekoNative.seekTo(ms);
                });
            });
            syncActiveLyricLine();
        } else if (state.plainLyrics) {
            box.innerHTML = state.plainLyrics.split(/\r?\n/).map((line) => `
                <div class="lyric-line active" style="font-size:16px;font-weight:600;opacity:0.9">${escapeHtml(line || "♪")}</div>
            `).join("");
        } else {
            box.innerHTML = `<div class="empty-state">Letra no disponible para esta pista todavía.</div>`;
        }
    }

    function syncActiveLyricLine() {
        if (!state.lyricsOpen || !state.parsedLyrics.length) return;
        let activeIdx = -1;
        for (let i = 0; i < state.parsedLyrics.length; i++) {
            if (state.positionMs + 250 >= state.parsedLyrics[i].timeMs) {
                activeIdx = i;
            } else {
                break;
            }
        }
        const nodes = $("lyrics-content").querySelectorAll(".lyric-line");
        nodes.forEach((n, i) => {
            const isAct = i === activeIdx;
            if (n.classList.contains("active") !== isAct) {
                n.classList.toggle("active", isAct);
                if (isAct) {
                    n.scrollIntoView({ behavior: "smooth", block: "center" });
                }
            }
        });
    }

    function openTrackInfoModal(track) {
        if (!track) return;
        $("info-modal-body").innerHTML = `
            <div style="display:flex;gap:12px;align-items:center;margin-bottom:6px">
                <img src="${escapeHtml(track.cover || track.coverSmall || 'nekomusic_logo.png')}" style="width:66px;height:66px;border-radius:12px;object-fit:cover" />
                <div>
                    <strong style="font-size:16px">${escapeHtml(track.title)}</strong>
                    <div style="color:var(--text-sub);font-size:13px">${escapeHtml(track.artist)}</div>
                </div>
            </div>
            <div class="info-row"><span>Álbum</span><span>${escapeHtml(track.album || "Sencillo")}</span></div>
            <div class="info-row"><span>Género</span><span>${escapeHtml(track.genre || "Música")}</span></div>
            <div class="info-row"><span>Año</span><span>${escapeHtml(track.year || "2026")}</span></div>
            <div class="info-row"><span>Duración</span><span>${fmtSec(track.durationSec)}</span></div>
            <div class="info-row"><span>Calidad de Audio</span><span>${escapeHtml(track.quality || "Hi-Fi 320kbps")}</span></div>
            <div class="info-row"><span>Popularidad</span><span>${track.popularity || 88}%</span></div>
            <div class="info-row"><span>Catálogo</span><span>NekoMusic Cloud</span></div>
            <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-top:6px">
                <button id="info-play-btn" class="glass-btn primary-btn">Reproducir</button>
                <button id="info-pl-btn" class="glass-btn">+ Playlist</button>
                ${track.albumId ? '<button id="info-alb-btn" class="glass-btn">Ver Álbum</button>' : ''}
                <button id="info-art-btn" class="glass-btn">Ver Artista</button>
            </div>
        `;
        $("info-modal").classList.remove("hidden");
        $("info-play-btn").onclick = () => {
            $("info-modal").classList.add("hidden");
            startPlayback(track, [track], 0);
        };
        $("info-pl-btn").onclick = () => {
            $("info-modal").classList.add("hidden");
            openAddToPlaylistModal(track);
        };
        const albBtn = $("info-alb-btn");
        if (albBtn) {
            albBtn.onclick = () => {
                $("info-modal").classList.add("hidden");
                $("full-player").classList.add("hidden");
                openAlbumView({ id: track.albumId, title: track.album, artist: track.artist, cover: track.cover });
            };
        }
        $("info-art-btn").onclick = () => {
            $("info-modal").classList.add("hidden");
            $("full-player").classList.add("hidden");
            openArtistView(track.artistId || "", track.artist);
        };
    }

    function renderLibrary() {
        const box = $("library-container");
        if (state.libTab === "favorites") {
            renderTrackList(box, state.favorites, false);
        } else if (state.libTab === "albums") {
            if (!state.savedAlbums.length) {
                box.innerHTML = `<div class="empty-state">Aún no guardas álbumes. Abre cualquier álbum y toca ♡ para guardarlo aquí.</div>`;
                return;
            }
            box.innerHTML = `<div class="album-grid">${renderAlbumCardsHtml(state.savedAlbums, "lib_alb")}</div>`;
            box.querySelectorAll('[data-alb-prefix="lib_alb"]').forEach((el) => {
                el.addEventListener("click", () => {
                    const alb = state.savedAlbums[Number(el.getAttribute("data-alb-idx"))];
                    if (alb) openAlbumView(alb);
                });
            });
        } else if (state.libTab === "history") {
            renderTrackList(box, state.history, false);
        } else {
            if (!state.playlists.length) {
                box.innerHTML = `<div class="empty-state">Aún no tienes playlists. Toca "+ Crear" para armar tu primera lista.</div>`;
                return;
            }
            box.innerHTML = state.playlists.map((pl, idx) => `
                <div class="glass-card playlist-card" data-pidx="${idx}">
                    <div>
                        <strong>${escapeHtml(pl.name)}</strong>
                        <div style="font-size:12px;color:var(--text-sub)">${pl.tracks.length} canciones</div>
                    </div>
                    <button class="glass-btn small-btn pl-play-btn" data-pidx="${idx}">▶</button>
                </div>
            `).join("");
            box.querySelectorAll(".playlist-card").forEach((card) => {
                card.addEventListener("click", (e) => {
                    const idx = Number(card.getAttribute("data-pidx"));
                    const pl = state.playlists[idx];
                    if (!pl) return;
                    if (e.target.closest(".pl-play-btn") && pl.tracks.length) {
                        startPlayback(pl.tracks[0], pl.tracks, 0);
                        return;
                    }
                    openPlaylistDetailModal(pl, idx);
                });
            });
        }
    }

    function openCreatePlaylistModal(trackToAdd) {
        $("playlist-modal-title").textContent = "Nueva Playlist";
        $("playlist-modal-body").innerHTML = `
            <div class="input-group">
                <label>Nombre de la playlist</label>
                <input id="new-pl-name" type="text" placeholder="Ej. Mix Neko Nocturno" />
            </div>
            <button id="save-new-pl" class="glass-btn primary-btn full-btn" style="margin-top:10px">Crear Playlist</button>
        `;
        $("playlist-modal").classList.remove("hidden");
        $("save-new-pl").onclick = () => {
            const name = ($("new-pl-name").value || "").trim();
            if (!name) return toast("Escribe un nombre");
            const pl = { id: "pl_" + Date.now(), name, tracks: trackToAdd ? [trackToAdd] : [] };
            state.playlists.unshift(pl);
            persistLibrary();
            renderProfile();
            $("playlist-modal").classList.add("hidden");
            toast("Playlist creada");
            if (state.activeTab === "library") renderLibrary();
        };
    }

    function openAddToPlaylistModal(track) {
        if (!track) return;
        $("playlist-modal-title").textContent = "Añadir a Playlist";
        const rows = state.playlists.map((pl, idx) => `
            <button class="glass-btn full-btn pick-pl-btn" data-pidx="${idx}" style="justify-content:space-between;margin-bottom:8px">
                <span>${escapeHtml(pl.name)}</span>
                <span style="opacity:0.7">${pl.tracks.length}</span>
            </button>
        `).join("");
        $("playlist-modal-body").innerHTML = `
            ${rows || '<p class="modal-desc" style="margin-bottom:10px">Crea tu primera playlist para guardar esta canción.</p>'}
            <button id="create-and-add-pl" class="glass-btn primary-btn full-btn">+ Nueva Playlist</button>
        `;
        $("playlist-modal").classList.remove("hidden");
        $("playlist-modal-body").querySelectorAll(".pick-pl-btn").forEach((btn) => {
            btn.onclick = () => {
                const pl = state.playlists[Number(btn.getAttribute("data-pidx"))];
                if (!pl.tracks.some((x) => x.id === track.id)) {
                    pl.tracks.push(track);
                    persistLibrary();
                    toast("Añadida a " + pl.name);
                } else {
                    toast("Ya está en " + pl.name);
                }
                $("playlist-modal").classList.add("hidden");
            };
        });
        $("create-and-add-pl").onclick = () => openCreatePlaylistModal(track);
    }

    function openPlaylistDetailModal(pl, idx) {
        $("playlist-modal-title").textContent = pl.name;
        $("playlist-modal-body").innerHTML = `
            <div id="pl-detail-list" class="track-list"></div>
            <button id="delete-pl-btn" class="glass-btn danger-btn full-btn" style="margin-top:12px">Eliminar Playlist</button>
        `;
        renderTrackList($("pl-detail-list"), pl.tracks, true);
        $("playlist-modal").classList.remove("hidden");
        $("delete-pl-btn").onclick = () => {
            state.playlists.splice(idx, 1);
            persistLibrary();
            renderProfile();
            $("playlist-modal").classList.add("hidden");
            renderLibrary();
            toast("Playlist eliminada");
        };
    }

    function renderThemesGrid() {
        $("theme-grid").innerHTML = THEMES.map((th) => `
            <button class="glass-btn theme-option ${state.settings.theme === th.id ? "active" : ""}" data-theme-id="${th.id}">
                <div class="theme-swatch" style="background:${th.swatch}"></div>
                <span>${escapeHtml(th.name)}</span>
            </button>
        `).join("");
        $("theme-grid").querySelectorAll(".theme-option").forEach((btn) => {
            btn.addEventListener("click", () => {
                state.settings.theme = btn.getAttribute("data-theme-id");
                applySettings();
                persistSettings();
                toast("Tema aplicado");
            });
        });
    }

    function switchTab(tab, fromBack) {
        if (!fromBack) state.navStack = [];
        state.activeTab = tab;
        document.querySelectorAll(".view").forEach((v) => v.classList.remove("active"));
        const target = $("view-" + tab);
        if (target) target.classList.add("active");
        document.querySelectorAll(".nav-item").forEach((n) => {
            n.classList.toggle("active", n.getAttribute("data-tab") === tab);
        });
        if (tab === "library") renderLibrary();
        if (tab === "profile") renderProfile();
    }

    window.handleAndroidBack = function () {
        const modals = ["github-modal", "audio-pro-modal", "info-modal", "playlist-modal", "queue-modal"];
        for (const id of modals) {
            if (!$(id).classList.contains("hidden")) {
                $(id).classList.add("hidden");
                return true;
            }
        }
        if (!$("full-player").classList.contains("hidden")) {
            $("full-player").classList.add("hidden");
            return true;
        }
        if (state.activeTab === "album" || state.activeTab === "artist") {
            popDetailView();
            return true;
        }
        if (state.activeTab !== "home") {
            switchTab("home");
            return true;
        }
        return false;
    };

    function bindEvents() {
        document.querySelectorAll(".auth-tab").forEach((tab) => {
            tab.addEventListener("click", () => {
                const mode = tab.getAttribute("data-auth-tab");
                document.querySelectorAll(".auth-tab").forEach((t) => t.classList.toggle("active", t === tab));
                $("login-form").classList.toggle("hidden", mode !== "login");
                $("register-form").classList.toggle("hidden", mode !== "register");
            });
        });

        $("login-form").addEventListener("submit", (e) => {
            e.preventDefault();
            const email = $("login-email").value;
            const pass = $("login-pass").value;
            $("login-error").classList.add("hidden");
            if (hasNative) {
                const res = JSON.parse(window.NekoNative.loginEmail(email, pass));
                if (res.ok) {
                    state.user = res.user;
                    showAuthOrApp();
                    toast("Bienvenido a NekoMusic");
                } else {
                    $("login-error").textContent = res.error || "Error al iniciar sesión";
                    $("login-error").classList.remove("hidden");
                }
            }
        });

        $("register-form").addEventListener("submit", (e) => {
            e.preventDefault();
            const name = $("reg-name").value;
            const email = $("reg-email").value;
            const pass = $("reg-pass").value;
            $("reg-error").classList.add("hidden");
            if (hasNative) {
                const res = JSON.parse(window.NekoNative.registerEmail(name, email, pass));
                if (res.ok) {
                    state.user = res.user;
                    showAuthOrApp();
                    toast("Cuenta creada con éxito");
                } else {
                    $("reg-error").textContent = res.error || "No se pudo crear la cuenta";
                    $("reg-error").classList.remove("hidden");
                }
            }
        });

        $("btn-open-github").addEventListener("click", () => {
            $("github-error").classList.add("hidden");
            $("github-modal").classList.remove("hidden");
        });

        $("close-github-modal").addEventListener("click", () => $("github-modal").classList.add("hidden"));

        $("btn-submit-github").addEventListener("click", async () => {
            const username = ($("github-username-input").value || "").trim();
            $("github-error").classList.add("hidden");
            if (!username) {
                $("github-error").textContent = "Escribe tu usuario de GitHub";
                $("github-error").classList.remove("hidden");
                return;
            }
            $("btn-submit-github").textContent = "Conectando...";
            const res = await callNativeAsync("loginGithub", username);
            $("btn-submit-github").textContent = "Iniciar sesión con GitHub";
            if (res && res.ok) {
                state.user = res.user;
                $("github-modal").classList.add("hidden");
                showAuthOrApp();
                toast("Conectado como @" + res.user.githubUser);
            } else {
                $("github-error").textContent = (res && res.error) || "Usuario no encontrado";
                $("github-error").classList.remove("hidden");
            }
        });

        $("btn-quick-guest").addEventListener("click", () => {
            if (hasNative) {
                const res = JSON.parse(window.NekoNative.loginQuick("Oyente Neko", "invitado@nekomusic.app", "quick"));
                state.user = res.user;
                showAuthOrApp();
                toast("Sesión rápida iniciada");
            }
        });

        document.querySelectorAll(".nav-item").forEach((item) => {
            item.addEventListener("click", () => switchTab(item.getAttribute("data-tab")));
        });

        $("album-back-btn").addEventListener("click", popDetailView);
        $("artist-back-btn").addEventListener("click", popDetailView);
        $("album-save-btn").addEventListener("click", toggleSaveCurrentAlbum);

        $("home-avatar-btn").addEventListener("click", () => switchTab("profile"));
        $("btn-go-themes").addEventListener("click", () => switchTab("themes"));

        $("btn-play-showcase").addEventListener("click", () => {
            const list = state.homeFeed.trending.length ? state.homeFeed.trending : state.homeFeed.rock;
            if (list && list.length) {
                startPlayback(list[0], list, 0);
            } else {
                switchTab("search");
            }
        });

        $("home-chips").querySelectorAll(".chip").forEach((chip) => {
            chip.addEventListener("click", () => {
                $("home-chips").querySelectorAll(".chip").forEach((c) => c.classList.toggle("active", c === chip));
                state.homeFilter = chip.getAttribute("data-filter");
                renderHomeSections();
            });
        });

        $("search-filter-bar").querySelectorAll(".chip").forEach((chip) => {
            chip.addEventListener("click", () => {
                $("search-filter-bar").querySelectorAll(".chip").forEach((c) => c.classList.toggle("active", c === chip));
                state.searchFilter = chip.getAttribute("data-sfilter");
                renderSearchResults();
            });
        });

        $("search-input").addEventListener("input", (e) => {
            clearTimeout(searchTimer);
            const val = e.target.value;
            $("search-clear").classList.toggle("hidden", !val);
            searchTimer = setTimeout(() => runSearch(val), 420);
        });

        $("search-input").addEventListener("keydown", (e) => {
            if (e.key === "Enter") {
                clearTimeout(searchTimer);
                runSearch($("search-input").value);
            }
        });

        $("search-clear").addEventListener("click", () => {
            $("search-input").value = "";
            runSearch("");
        });

        $("search-tags").querySelectorAll(".chip").forEach((chip) => {
            chip.addEventListener("click", () => {
                const q = chip.getAttribute("data-q");
                $("search-input").value = q;
                runSearch(q);
            });
        });

        document.querySelectorAll(".library-tabs .chip").forEach((tab) => {
            tab.addEventListener("click", () => {
                document.querySelectorAll(".library-tabs .chip").forEach((t) => t.classList.toggle("active", t === tab));
                state.libTab = tab.getAttribute("data-lib-tab");
                renderLibrary();
            });
        });

        $("btn-new-playlist").addEventListener("click", () => openCreatePlaylistModal(null));

        $("btn-pick-bg").addEventListener("click", () => {
            if (hasNative) window.NekoNative.pickBackgroundImage();
        });

        $("btn-reset-bg").addEventListener("click", () => {
            if (hasNative) window.NekoNative.resetBackgroundImage();
        });

        $("range-glass").addEventListener("input", (e) => {
            state.settings.glassOpacity = Number(e.target.value);
            applySettings();
            persistSettings();
        });

        $("range-blur").addEventListener("input", (e) => {
            state.settings.bgBlur = Number(e.target.value);
            applySettings();
            persistSettings();
        });

        $("range-dim").addEventListener("input", (e) => {
            state.settings.bgDim = Number(e.target.value);
            applySettings();
            persistSettings();
        });

        $("btn-creator-github").addEventListener("click", () => {
            if (hasNative) window.NekoNative.openExternalUrl("https://github.com/xrljosedv");
        });

        $("btn-save-api").addEventListener("click", () => {
            state.settings.customApiUrl = ($("custom-api-input").value || "").trim();
            persistSettings();
            toast("Servidor guardado");
        });

        $("btn-logout").addEventListener("click", () => {
            if (hasNative) window.NekoNative.logout();
            state.user = null;
            showAuthOrApp();
            toast("Sesión cerrada");
        });

        $("mini-open-full").addEventListener("click", () => $("full-player").classList.remove("hidden"));
        $("fp-close").addEventListener("click", () => $("full-player").classList.add("hidden"));
        $("mini-play").addEventListener("click", () => hasNative && window.NekoNative.togglePlayPause());
        $("fp-play").addEventListener("click", () => hasNative && window.NekoNative.togglePlayPause());
        $("fp-next").addEventListener("click", () => hasNative && window.NekoNative.playNext());
        $("fp-prev").addEventListener("click", () => hasNative && window.NekoNative.playPrev());
        $("mini-fav").addEventListener("click", () => toggleFavorite(state.currentTrack));
        $("fp-fav-btn").addEventListener("click", () => toggleFavorite(state.currentTrack));
        $("fp-info-btn").addEventListener("click", () => openTrackInfoModal(state.currentTrack));

        $("fp-open-album-link").addEventListener("click", () => {
            const t = state.currentTrack;
            if (t && t.albumId) {
                $("full-player").classList.add("hidden");
                openAlbumView({ id: t.albumId, title: t.album, artist: t.artist, cover: t.cover });
            }
        });

        $("fp-artist").addEventListener("click", () => {
            const t = state.currentTrack;
            if (t && t.artist) {
                $("full-player").classList.add("hidden");
                openArtistView(t.artistId || "", t.artist);
            }
        });

        $("fp-shuffle").addEventListener("click", () => {
            state.shuffle = !state.shuffle;
            if (hasNative) window.NekoNative.setShuffle(state.shuffle);
            updatePlayerUI();
        });

        $("fp-repeat").addEventListener("click", () => {
            state.repeatMode = (state.repeatMode + 1) % 3;
            if (hasNative) window.NekoNative.setRepeatMode(state.repeatMode);
            updatePlayerUI();
        });

        $("fp-seek").addEventListener("input", () => {
            state.isSeeking = true;
        });

        $("fp-seek").addEventListener("change", (e) => {
            state.isSeeking = false;
            const dur = state.durationMs > 0 ? state.durationMs : ((state.currentTrack?.durationSec || 0) * 1000);
            const targetMs = Math.round((Number(e.target.value) / 1000) * dur);
            if (hasNative) window.NekoNative.seekTo(targetMs);
        });

        $("btn-toggle-lyrics").addEventListener("click", () => {
            state.lyricsOpen = !state.lyricsOpen;
            $("fp-art-view").classList.toggle("hidden", state.lyricsOpen);
            $("fp-lyrics-view").classList.toggle("hidden", !state.lyricsOpen);
            if (state.lyricsOpen) loadLyricsForCurrent();
        });

        $("btn-close-lyrics").addEventListener("click", () => {
            state.lyricsOpen = false;
            $("fp-art-view").classList.remove("hidden");
            $("fp-lyrics-view").classList.add("hidden");
        });

        $("btn-audio-pro").addEventListener("click", () => {
            syncAudioProHighlight();
            $("audio-pro-modal").classList.remove("hidden");
        });
        $("close-audio-pro").addEventListener("click", () => $("audio-pro-modal").classList.add("hidden"));

        $("eq-grid").querySelectorAll("button").forEach((btn) => {
            btn.addEventListener("click", () => {
                const preset = btn.getAttribute("data-eq");
                state.eqPreset = preset;
                state.settings.eqPreset = preset;
                persistSettings();
                if (hasNative) window.NekoNative.setEqualizerPreset(preset);
                syncAudioProHighlight();
                toast("Ecualizador: " + btn.textContent);
            });
        });

        $("speed-grid").querySelectorAll("button").forEach((btn) => {
            btn.addEventListener("click", () => {
                const sp = Number(btn.getAttribute("data-speed"));
                state.speed = sp;
                if (hasNative) window.NekoNative.setPlaybackSpeed(sp);
                syncAudioProHighlight();
                toast("Velocidad: " + sp + "x");
            });
        });

        $("sleep-grid").querySelectorAll("button").forEach((btn) => {
            btn.addEventListener("click", () => {
                const mins = Number(btn.getAttribute("data-sleep"));
                if (hasNative) window.NekoNative.setSleepTimer(mins);
                toast(mins > 0 ? "Se pausará en " + mins + " min" : "Temporizador desactivado");
                $("audio-pro-modal").classList.add("hidden");
            });
        });

        $("btn-open-queue").addEventListener("click", () => {
            renderTrackList($("queue-list"), state.queue, true);
            $("queue-modal").classList.remove("hidden");
        });

        $("btn-add-to-playlist").addEventListener("click", () => openAddToPlaylistModal(state.currentTrack));

        $("close-info-modal").addEventListener("click", () => $("info-modal").classList.add("hidden"));
        $("close-playlist-modal").addEventListener("click", () => $("playlist-modal").classList.add("hidden"));
        $("close-queue-modal").addEventListener("click", () => $("queue-modal").classList.add("hidden"));
    }

    function init() {
        bindEvents();
        if (hasNative) {
            try {
                const initData = JSON.parse(window.NekoNative.getInitData());
                state.user = initData.user || null;
                state.settings = Object.assign(state.settings, initData.settings || {});
                state.favorites = Array.isArray(initData.favorites) ? initData.favorites : [];
                state.savedAlbums = Array.isArray(initData.savedAlbums) ? initData.savedAlbums : [];
                state.playlists = Array.isArray(initData.playlists) ? initData.playlists : [];
                state.history = Array.isArray(initData.history) ? initData.history : [];
                state.eqPreset = state.settings.eqPreset || "normal";
            } catch (_) {
            }
        }
        applySettings();
        showAuthOrApp();
        setTimeout(() => {
            const sp = $("splash-screen");
            sp.style.opacity = "0";
            setTimeout(() => sp.classList.add("hidden"), 450);
        }, 900);
    }

    document.addEventListener("DOMContentLoaded", init);
})();
