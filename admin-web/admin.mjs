const find = id => document.getElementById(id);
const themePicker = find('portal-theme');
function applyTheme(value) {
    if (![...themePicker.options].some(option => option.value === value)) value = 'original';
    document.documentElement.dataset.theme = value;
    themePicker.value = value;
}
try { applyTheme(localStorage.getItem('channelcast-portal-theme')); } catch { applyTheme('original'); }
themePicker.addEventListener('change', () => {
    applyTheme(themePicker.value);
    try { localStorage.setItem('channelcast-portal-theme', themePicker.value); } catch {}
});
const status = (message, tone = 'info') => {
    find('status').textContent = message;
    find('status').dataset.tone = tone;
};
let token;
let catalogueRevision = 0;
let catalogueState;
let genreRevision = 0;
let selectionRevision = 0;
let searchTimer;
const selected = new Map();
const tvCache = new Map();
let channelRows = [];
let channelPage = 0;
let showingChannel = false;
let activePage = 'dashboard';
const channelSelection = new Set();
const channelPageSize = 30;
let wizardStep = 0;
let mediaLibrary = '';
let guideRequest;
let guideSelection = 0;
let viewers = [];
let viewRevision = 0;
let draft = [];
let draftId = null;
let addingToLineup = false;
let draftModified = false;
let createMethod = 'manual';
const visibleGroups = [];
function selectionCount() {
    const duration = [...selected.values()].reduce((sum, row) => sum + row.durationMs, 0);
    find('selected-count').textContent = selected.size + ' selected' + (duration ? ' · ' + Math.round(duration / 60000) + ' min' : '');
    for (const { input, episodes } of visibleGroups) {
        const count = episodes.filter(item => selected.has(item.itemId)).length;
        input.checked = count === episodes.length;
        input.indeterminate = count > 0 && count < episodes.length;
    }
}

async function api(path, payload, method = payload ? 'POST' : 'GET') {
    const response = await fetch(path, {
        method,
        headers: { ...(token ? { Authorization: 'Bearer ' + token } : {}),
            ...(payload ? { 'Content-Type': 'application/json' } : {}) },
        body: payload ? JSON.stringify(payload) : undefined,
    });
    const data = await response.json();
    if (!response.ok) throw Object.assign(new Error(data.error ?? 'Request failed.'), { status: response.status });
    return data;
}

function options(element, values, label) {
    element.replaceChildren(...values.map(value => new Option(value[label], value.id)));
}

async function channels() {
    guideRequest = undefined;
    const previous = find('channels').value;
    try { channelRows = await api('/lab/channels'); }
    catch (error) {
        if (error.status !== 404) throw error;
        channelRows = (await api('/channels')).map((row, index) => ({ ...row, number: index + 1 }));
    }
    const ids = new Set(channelRows.map(row => row.id));
    for (const id of channelSelection) if (!ids.has(id)) channelSelection.delete(id);
    for (const id of ['channel-category', 'schedule-category']) {
        const select = find(id);
        const value = select.value;
        const categories = [...new Set(channelRows.map(channelCategory))].sort();
        select.replaceChildren(new Option('All categories', ''), ...categories.map(category => new Option(category, category)));
        if (categories.includes(value)) select.value = value;
    }
    options(find('channels'), channelRows, 'name');
    if (channelRows.some(row => row.id === previous)) find('channels').value = previous;
    renderDirectory();
    if (!find('view-panel').hidden && (!draftModified || draftId !== find('channels').value)) await refreshChannelView();
}

function channelCategory(row) {
    if (row.source?.[0] === 'plex-playlist') return 'Plex playlist';
    if (row.source?.[3] === 'station') return 'TV network';
    if (row.source?.[3] === 'recent') return 'Smart channels';
    if (row.source?.[3] === 'collection') return 'Collection';
    if (row.source?.[2]) return row.source[2];
    return 'Custom';
}

function matchingChannels() {
    const search = find('channel-search').value.trim().toLowerCase();
    const enabled = find('channel-filter').value;
    const origin = find('channel-origin').value;
    const category = find('channel-category').value;
    const order = find('channel-sort').value;
    return channelRows.filter(row => (!search || row.name.toLowerCase().includes(search)) &&
        (!enabled || row.enabled === (enabled === 'on')) && (!origin || Boolean(row.source) === (origin === 'generated')) &&
        (!category || channelCategory(row) === category))
        .sort((a, b) => order === 'number' ? a.number - b.number :
            order === 'programmes' ? (b.programmes ?? 0) - (a.programmes ?? 0) || a.name.localeCompare(b.name) :
                a.name.localeCompare(b.name));
}

const logoCache = new Map();
function channelLogo(row) {
    const logo = document.createElement('span');
    logo.className = 'channel-logo';
    logo.setAttribute('aria-hidden', 'true');
    logo.textContent = row.number ?? row.name.slice(0, 2).toUpperCase();
    if (row.hasArtwork) {
        if (logoCache.size >= 120 && !logoCache.has(row.id)) logoCache.delete(logoCache.keys().next().value);
        if (!logoCache.has(row.id)) logoCache.set(row.id, api('/channels/' + row.id + '/options').catch(() => ({})));
        logoCache.get(row.id).then(({ thumbnail }) => {
            if (!thumbnail || !logo.isConnected) return;
            const image = document.createElement('img');
            image.alt = '';
            image.src = thumbnail;
            logo.replaceChildren(image);
        });
    }
    return logo;
}

function renderDirectory() {
    const current = find('channels').value;
    const matches = matchingChannels();
    const pages = Math.max(1, Math.ceil(matches.length / channelPageSize));
    channelPage = Math.min(channelPage, pages - 1);
    const visible = matches.slice(channelPage * channelPageSize, (channelPage + 1) * channelPageSize);
    find('channel-count').textContent = matches.length === channelRows.length ? channelRows.length : matches.length + ' of ' + channelRows.length;
    find('channel-page').textContent = 'Page ' + (channelPage + 1) + ' of ' + pages +
        (channelSelection.size ? ' · ' + channelSelection.size + ' selected' : '');
    find('channel-prev').disabled = channelPage === 0;
    find('channel-next').disabled = channelPage >= pages - 1;
    find('channel-apply').disabled = !channelSelection.size;
    find('channel-select-page').checked = visible.length > 0 && visible.every(row => channelSelection.has(row.id));
    find('channel-select-page').indeterminate = !find('channel-select-page').checked && visible.some(row => channelSelection.has(row.id));
    find('channel-empty').hidden = channelRows.length > 0;
    find('channel-detail').hidden = !current || !showingChannel;
    document.querySelector('.channel-directory').hidden = Boolean(current && showingChannel);
    find('detail-channel-name').textContent = channelRows.find(channel => channel.id === current)?.name ?? '';
    find('channel-toggles').replaceChildren(...visible.map(channel => {
        const row = document.createElement('div');
        row.className = 'channel-row';
        const identity = document.createElement('div');
        identity.className = 'channel-ident';
        const select = document.createElement('input');
        select.type = 'checkbox';
        select.checked = channelSelection.has(channel.id);
        select.setAttribute('aria-label', 'Select ' + channel.name);
        select.onchange = () => {
            if (select.checked) channelSelection.add(channel.id);
            else channelSelection.delete(channel.id);
            renderDirectory();
        };
        const choose = document.createElement('button');
        choose.type = 'button';
        choose.className = 'channel-select';
        const title = document.createElement('span');
        title.textContent = channel.name;
        const meta = document.createElement('small');
        meta.textContent = [channelCategory(channel), channel.current].filter(Boolean).join(' · ');
        choose.append(title, meta);
        choose.setAttribute('aria-pressed', String(channel.id === current));
        choose.addEventListener('click', () => selectChannel(channel.id, true));
        const toggle = document.createElement('input');
        toggle.type = 'checkbox';
        toggle.className = 'channel-switch';
        toggle.setAttribute('role', 'switch');
        toggle.setAttribute('aria-label', 'Enable ' + channel.name);
        toggle.checked = channel.enabled;
        toggle.addEventListener('change', async () => {
            const enabled = toggle.checked;
            toggle.disabled = true;
            try {
                await api('/channels/' + channel.id + '/options', { enabled });
                channel.enabled = enabled;
                renderDirectory();
                status(channel.name + (enabled ? ' enabled.' : ' disabled.'));
            }
            catch (error) { toggle.checked = !enabled; status(error.message); }
            finally { toggle.disabled = false; }
        });
        identity.append(select, channelLogo(channel), choose);
        const count = document.createElement('span');
        count.className = 'programme-count';
        count.textContent = channel.programmes ?? '—';
        const controls = document.createElement('div');
        const state = document.createElement('span');
        state.className = 'channel-status' + (channel.enabled ? ' enabled' : '');
        state.textContent = channel.enabled ? 'Enabled' : 'Disabled';
        controls.append(state, toggle);
        row.append(identity, count, controls);
        return row;
    }));
    if (!matches.length) find('channel-toggles').textContent = 'No channels match these filters.';
}

async function selectChannel(id, focusRow = false) {
    const unchanged = id === find('channels').value && draftId === id;
    if (draftModified && id !== draftId && !window.confirm('Discard unsaved lineup changes?')) return false;
    find('channels').value = id;
    showingChannel = true;
    renderDirectory();
    if (!unchanged) selectDetail('overview');
    if (focusRow) find('detail-channel-name').focus();
    if (!unchanged) await refreshChannelView();
    return true;
}

function selectDetail(active) {
    for (const tab of ['overview','lineup','scheduling','art','access','stats']) {
        find(tab + '-detail-tab').setAttribute('aria-pressed', String(active === tab));
    }
    find('channel-overview').hidden = active !== 'overview';
    find('rename-channel').hidden = active !== 'overview';
    find('channel-rules').hidden = !['lineup','scheduling'].includes(active);
    find('channel-content-fields').hidden = active !== 'lineup';
    find('channel-scheduling-fields').hidden = active !== 'scheduling';
    if (active === 'scheduling') showWeekly().catch(error => status(error.message, 'error'));
    find('channel-art').hidden = active !== 'art';
    find('channel-access-panel').hidden = active !== 'access';
    find('channel-stats').hidden = active !== 'stats';
    if (active === 'stats') {
        const id = find('channels').value;
        valuesList('channel-stats', [['Statistics', 'Loading…']]);
        api('/lab/channels/' + id + '/statistics').then(row => {
            if (find('channels').value !== id) return;
            valuesList('channel-stats', [['Active sessions', row.sessions],
                ['Bandwidth', (row.bandwidthBps / 1e6).toFixed(1) + ' Mb/s'],
                ['Users with recorded history', row.users ?? 'Unavailable'],
                ['Estimated time watched', row.watchedMs == null ? 'Unavailable' : Math.round(row.watchedMs / 60000) + ' min'],
                ['Last watched', row.lastAt ? new Date(row.lastAt).toLocaleString('en-GB') : 'No recorded playback']]);
        }).catch(error => {
            if (find('channels').value === id) valuesList('channel-stats', [['Statistics', error.message]]);
        });
    }
    if (active === 'overview') {
        const row = channelRows.find(channel => channel.id === find('channels').value);
        if (row) find('rename-channel').elements.name.value = row.name;
        if (row) valuesList('channel-overview', [['Channel number', row.number], ['Category', channelCategory(row)],
            ['Status', row.enabled ? 'Enabled' : 'Disabled'], ['Programmes', row.programmes ?? 'Unavailable'],
            ['Current programme', row.current ?? 'None']]);
    }
}

function channelRules() {
    const rules = channelRows.find(row => row.id === find('channels').value)?.rules ?? {};
    const form = find('channel-rules');
    form.elements.episodesPerRun.value = rules.episodesPerRun ?? 1;
    form.elements.order.value = rules.randomEpisodes ? 'shuffle' : rules.preserveOrder === false ? 'sequence' : 'manual';
}

function renderLineup() {
    const list = find('lineup-editor');
    find('lineup-count').textContent = draft.length + (draft.length === 1 ? ' title' : ' titles');
    list.replaceChildren(...draft.map((item, index) => {
        const row = document.createElement('li');
        const label = document.createElement('span');
        label.textContent = item.title;
        row.append(label);
        for (const [name, delta] of [['Move up', -1], ['Move down', 1], ['Remove', 0]]) {
            const control = document.createElement('button');
            control.type = 'button';
            control.textContent = delta === -1 ? '↑' : delta === 1 ? '↓' : 'Remove';
            control.title = name;
            control.setAttribute('aria-label', name + ' ' + item.title);
            control.disabled = delta !== 0 && (index + delta < 0 || index + delta >= draft.length);
            control.addEventListener('click', () => {
                if (delta === 0) draft.splice(index, 1);
                else [draft[index], draft[index + delta]] = [draft[index + delta], draft[index]];
                draftModified = true;
                renderLineup();
                list.children[Math.min(Math.max(0, index + delta), draft.length - 1)]?.querySelector('button:not(:disabled)')?.focus();
            });
            row.append(control);
        }
        return row;
    }));
    if (!draft.length) list.textContent = 'No titles selected.';
}

async function refreshChannelView() {
    const revision = ++viewRevision;
    const id = find('channels').value;
    const thumbnail = find('thumbnail-preview');
    thumbnail.hidden = true;
    thumbnail.removeAttribute('src');
    find('thumbnail-file').value = '';
    draftId = null;
    draftModified = false;
    draft = [];
    find('lineup-start').textContent = '';
    find('planned-lineups').replaceChildren();
    find('refresh-lineup-source').hidden = true;
    renderLineup();
    if (!id) return;
    try {
        const [art, lineup] = await Promise.all([api('/channels/' + id + '/options'), api('/channels/' + id + '/lineup')]);
        if (viewRevision !== revision) return;
        if (art.thumbnail) {
            thumbnail.src = art.thumbnail;
            thumbnail.hidden = false;
        }
        draftId = id;
        draft = lineup.lineup;
        const refresh = find('refresh-lineup-source');
        refresh.hidden = !lineup.source;
        refresh.textContent = lineup.source?.[0] === 'plex-playlist' ? 'Refresh from Plex playlist' :
            lineup.source?.[3] === 'station' ? 'Refresh from TV station' : lineup.source?.[3] === 'recent' ? 'Refresh recently added titles' :
            lineup.source?.[3] === 'collection' ? 'Refresh from collection' : 'Refresh from genre';
        const form = find('channel-rules');
        form.elements.repeat.value = lineup.repeat ? 'repeat' : 'once';
        form.elements.startsAt.value = '';
        form.elements.startMode.value = 'boundary';
        form.elements.startsAt.required = false;
        find('lineup-start').textContent = 'Times use this browser’s local time zone. Exact starts can end the current programme early.';
        find('planned-lineups').replaceChildren(...(lineup.planned ?? []).map(change =>
            node('li', new Date(change.startsAt).toLocaleString() + ' · ' + change.programmes +
                ' programmes · ' + (change.repeat ? 'Repeats' : 'Plays once'))));
        channelRules();
        renderLineup();
    } catch (error) {
        if (viewRevision === revision) status(error.message);
    }
}

const halfHour = 1800000;
const maxScheduleRequest = 12 * halfHour;
let scheduleDate = new Date();
let scheduleFocus = Date.now();
let scheduleChannelFocus = '';
let gridRevision = 0;
function localDate(date) {
    const local = new Date(date - date.getTimezoneOffset() * 60000);
    return local.toISOString().slice(0, 10);
}

async function refreshSchedule() {
    const revision = ++gridRevision;
    guideSelection++;
    find('guide-selection').hidden = true;
    const date = new Date(scheduleDate);
    date.setHours(0, 0, 0, 0);
    const nextDay = new Date(date);
    nextDay.setDate(date.getDate() + 1);
    const from = +date;
    const to = +nextDay;
    const duration = to - from;
    const slots = Math.ceil(duration / halfHour);
    find('schedule-day').value = localDate(date);
    const monday = new Date(date);
    monday.setDate(date.getDate() - (date.getDay() + 6) % 7);
    monday.setHours(0, 0, 0, 0);
    const dayFormat = new Intl.DateTimeFormat(undefined, { weekday: 'short', day: 'numeric', month: 'short' });
    const clock = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' });
    find('schedule-week').replaceChildren(...Array.from({ length: 7 }, (_, index) => {
        const day = new Date(monday);
        day.setDate(monday.getDate() + index);
        const control = document.createElement('button');
        control.type = 'button';
        control.textContent = dayFormat.format(day);
        control.setAttribute('aria-pressed', String(localDate(day) === localDate(date)));
        control.onclick = () => showScheduleDay(day);
        return control;
    }));
    const grid = find('schedule-grid');
    const scroller = find('schedule-scroll');
    const oldLeft = scroller.scrollLeft;
    const oldTop = scroller.scrollTop;
    grid.replaceChildren();
    grid.style.setProperty('--schedule-slots', slots);
    grid.style.setProperty('--schedule-slot', find('schedule-zoom').value + 'rem');
    find('schedule-status').textContent = 'Loading schedule…';
    try {
        if (guideRequest?.from !== from || Date.now() >= guideRequest.expires) {
            const windows = [];
            for (let start = from; start < to; start += maxScheduleRequest) {
                windows.push(api('/lab/schedule?from=' + start + '&to=' + Math.min(to, start + maxScheduleRequest)));
            }
            guideRequest = { from, expires: Date.now() + 15000, result: Promise.all(windows) };
        }
        const results = await guideRequest.result;
        if (revision !== gridRevision) return;
        const channels = new Map();
        for (const batch of results) {
            for (const channel of batch) {
                if (!channels.has(channel.id)) channels.set(channel.id, { ...channel, programmes: new Map() });
                const programmes = channels.get(channel.id).programmes;
                for (const item of channel.programmes) programmes.set(item.id, item);
            }
        }
        const filter = find('schedule-filter').value.trim().toLowerCase();
        const category = find('schedule-category').value;
        const directory = new Map(channelRows.map(row => [row.id, row]));
        for (const [id, channel] of channels) {
            if (!channel.name.toLowerCase().includes(filter) ||
                category && channelCategory(directory.get(id) ?? channel) !== category) channels.delete(id);
        }
        find('schedule-status').textContent = channels.size ? '' :
            filter || category ? 'No channels match these filters.' : 'Create a channel to see a schedule.';
        if (!channels.size) return;
        const heading = document.createElement('div');
        heading.className = 'schedule-row schedule-heading';
        const column = document.createElement('span');
        column.className = 'channel-name';
        column.textContent = 'Channel';
        const times = document.createElement('div');
        times.className = 'timeline-times';
        for (let index = 0; index < slots; index++) {
            const time = document.createElement('time');
            time.textContent = clock.format(from + index * halfHour);
            times.append(time);
        }
        heading.append(column, times);
        grid.append(heading);
        let focusRow;
        const rows = document.createDocumentFragment();
        for (const channel of channels.values()) {
            const row = document.createElement('div');
            row.className = 'schedule-row';
            const name = document.createElement('button');
            name.type = 'button';
            name.className = 'channel-name';
            const info = directory.get(channel.id);
            if (info) name.append(node('span', String(info.number), 'guide-channel-number'), channelLogo(info));
            name.append(node('span', channel.name + (channel.enabled ? '' : ' · Off'), 'guide-channel-label'));
            name.onclick = async () => {
                if (!await selectChannel(channel.id)) return;
                selectDetail('lineup');
                switchTab(true, true);
            };
            const timeline = document.createElement('div');
            timeline.className = 'timeline';
            if (!channel.programmes.size) {
                const empty = document.createElement('span');
                empty.className = 'schedule-empty';
                empty.textContent = 'No programmes scheduled';
                timeline.append(empty);
            }
            for (const item of channel.programmes.values()) {
                const tile = document.createElement('button');
                tile.type = 'button';
                tile.className = item.startsAt <= Date.now() && item.endsAt > Date.now() ? 'programme on-air' : 'programme';
                tile.style.left = ((Math.max(from, item.startsAt) - from) / duration * 100) + '%';
                tile.style.width = ((Math.min(to, item.endsAt) - Math.max(from, item.startsAt)) / duration * 100) + '%';
                tile.title = item.title + ' · ' + clock.format(item.startsAt) + '–' + clock.format(item.endsAt);
                tile.textContent = item.title;
                tile.onclick = async () => {
                    const selection = ++guideSelection;
                    find('guide-selection').hidden = false;
                    const label = channel.name + ' · ' + tile.title;
                    find('guide-selection').textContent = label;
                    const occurrence = /^[a-f0-9-]{36}\/(\d+)\/(\d+)$/.exec(item.id);
                    if (!occurrence) return;
                    try {
                        const details = await api('/channels/' + channel.id + '/programmes/' + occurrence[1] + '/' + occurrence[2] + '/details');
                        if (selection === guideSelection) find('guide-selection').textContent = [label, details.summary].filter(Boolean).join(' · ');
                    } catch { /* The guide retains the scheduled title and time. */ }
                };
                timeline.append(tile);
            }
            const now = Date.now();
            if (now >= from && now < to) {
                const marker = node('span', '', 'schedule-now-marker');
                marker.style.left = ((now - from) / duration * 100) + '%';
                marker.setAttribute('aria-hidden', 'true');
                timeline.append(marker);
            }
            row.append(name, timeline);
            if (channel.id === scheduleChannelFocus) focusRow = row;
            rows.append(row);
        }
        grid.append(rows);
        scroller.scrollLeft = scheduleFocus === null ? oldLeft :
            (scheduleFocus - from) / duration * times.offsetWidth;
        scroller.scrollTop = focusRow ? focusRow.offsetTop - heading.offsetHeight : oldTop;
        scheduleFocus = null;
        scheduleChannelFocus = '';
    } catch (error) {
        if (revision === gridRevision) {
            guideRequest = undefined;
            find('schedule-status').textContent = error.message;
        }
    }
}

function showScheduleDay(date, focus = +date) {
    scheduleDate = date;
    scheduleFocus = focus;
    refreshSchedule();
}

let loadingPlayback = false;
async function refreshPlayback() {
    if (!token || find('activity-panel').hidden || find('workspace').hidden || loadingPlayback) return;
    loadingPlayback = true;
    try {
        const sessions = await api('/lab/playback');
        const list = node('table', '', 'activity-table');
        const heading = list.createTHead().insertRow();
        for (const label of ['User','Programme','Channel','Server','Playback','Quality','Bandwidth','Delivered','Session age']) {
            const cell = node('th', label);
            cell.scope = 'col';
            heading.append(cell);
        }
        const body = list.createTBody();
        for (const session of sessions) {
            const channel = channelRows.find(row => row.id === session.channel)?.name;
            const row = body.insertRow();
            for (const value of [session.viewer, session.title, channel, session.provider,
                session.delivering ? session.mode : session.mode + ' requested · waiting for media',
                session.resolution,
                Number.isFinite(session.bitsPerSecond) && (session.bitsPerSecond / 1e6).toFixed(1) + ' Mb/s',
                Number.isFinite(session.bytesDelivered) && (session.bytesDelivered / 1e6).toFixed(1) + ' MB',
                Number.isFinite(session.sessionAgeSeconds) && session.sessionAgeSeconds + ' s',
            ]) row.insertCell().textContent = value || '—';
        }
        const wrapper = node('div', '', 'table-scroll');
        wrapper.append(list);
        find('playing-list').replaceChildren(sessions.length ? wrapper : document.createTextNode('No active ChannelCast playback.'));
    } catch (error) {
        find('playing-list').textContent = error.message;
    } finally {
        loadingPlayback = false;
    }
}

function syncViewerGrant() {
    const viewer = viewers.find(row => row.name === find('viewer-grant-name').value);
    const channel = find('viewer-grant-channel').value;
    find('viewer-grant-removed').checked = Boolean(viewer?.removedChannels.includes(channel));
    find('viewer-save-access').disabled = !viewer || !channel;
}

async function refreshViewers(selectedName = find('viewer-grant-name').value) {
    const [accounts, sessions] = await Promise.all([api('/accounts'), api('/lab/playback').catch(() => null)]);
    viewers = accounts;
    const playing = new Set(sessions?.filter(row => row.delivering).map(row => row.viewer));
    const list = document.createElement('ul');
    list.className = 'data-list';
    const names = new Map(channelRows.map(channel => [channel.id, channel.name]));
    for (const viewer of viewers) {
        const row = document.createElement('li');
        const name = document.createElement('strong');
        name.textContent = viewer.name;
        const removed = viewer.removedChannels.map(id => names.get(id)).filter(Boolean);
        row.append(name, ' · ' + (playing.has(viewer.name) ? 'Watching now' : sessions ? 'Idle' : 'Playback status unavailable'),
            ' · ' + (removed.length ? 'Access removed for ' + removed.join(', ') : 'All enabled channels'));
        const minutes = Math.floor(viewer.watchedMs / 60000);
        const last = viewer.lastWatched;
        for (const value of [
            'Time watched · ' + (viewer.watchedMs < 60000 && viewer.watchedMs > 0 ? 'Less than 1 min' :
                Math.floor(minutes / 60) + ' h ' + minutes % 60 + ' min'),
            'Last watched · ' + (last ? [last.title, names.get(last.channel), new Date(last.at).toLocaleString()]
                .filter(Boolean).join(' · ') : 'No recorded playback'),
            'Most watched channel · ' + (names.get(viewer.mostWatchedChannel) ??
                (viewer.mostWatchedChannel ? 'Deleted channel' : 'No recorded watch time')),
        ]) {
            const detail = document.createElement('div');
            detail.textContent = value;
            row.append(detail);
        }
        const remove = document.createElement('button');
        remove.type = 'button';
        remove.textContent = 'Delete user';
        remove.setAttribute('aria-label', 'Delete user ' + viewer.name);
        remove.addEventListener('click', action(async () => {
            if (!window.confirm('Delete ' + viewer.name + '? This ends their sessions and removes their watch history.')) return;
            remove.disabled = true;
            try {
                await api('/accounts/' + encodeURIComponent(viewer.name), undefined, 'DELETE');
                status('User deleted.');
                await refreshViewers();
            } finally {
                remove.disabled = false;
            }
        }));
        row.append(remove);
        list.append(row);
    }
    find('viewer-list').replaceChildren(viewers.length ? list : 'No user accounts yet.');
    const preferencesUser = find('viewer-preferences-name');
    const preferenceName = preferencesUser.value || selectedName;
    options(preferencesUser, viewers.map(row => ({ id: row.name, label: row.name })), 'label');
    if (viewers.some(row => row.name === preferenceName)) preferencesUser.value = preferenceName;
    await refreshSharedPreferences();
    const viewerSelect = find('viewer-grant-name');
    viewerSelect.replaceChildren(...viewers.map(viewer => new Option(viewer.name, viewer.name)));
    if (viewers.some(viewer => viewer.name === selectedName)) viewerSelect.value = selectedName;
    const channelSelect = find('viewer-grant-channel');
    const previousChannel = channelSelect.value;
    options(channelSelect, channelRows, 'name');
    if (channelRows.some(channel => channel.id === previousChannel)) channelSelect.value = previousChannel;
    syncViewerGrant();
}

function switchTab(view, keepDraft = false) {
    const active = typeof view === 'string' ? view : view ? 'view' : 'create';
    if (activePage === 'media' && active !== 'media') {
        mediaLibrary = '';
        find('channel').prepend(find('programme-picker'));
        find('media-browser').hidden = true;
        catalogueRevision++;
    }
    activePage = active;
    for (const tab of ['view','create','schedule','activity','viewers','dashboard','media','servers','settings']) {
        find(tab + '-panel').hidden = tab !== active;
        if (tab !== 'create') find(tab + '-tab').setAttribute('aria-pressed', String(tab === active || tab === 'view' && active === 'create'));
    }
    find('create-tab').hidden = active !== 'view';
    find('auto-build-tab').hidden = active !== 'view';
    find('page-title').textContent = {view:'Channels',create:addingToLineup ? 'Add programmes' : 'Channel Builder',
        schedule:'TV guide',activity:'Activity',viewers:'Users',dashboard:'Dashboard',media:'Media library',
        servers:'Media servers',settings:'Settings'}[active];
    if (['dashboard','servers','settings'].includes(active)) refreshDashboard();
    if (active === 'media') renderMediaLibraries();
    if (active === 'create') renderWizard();
    if (active === 'view' && !keepDraft && draftId !== find('channels').value) refreshChannelView();
    if (active === 'activity') {
        refreshPlayback();
        refreshDashboard();
    }
    if (active === 'schedule') refreshSchedule();
    if (active === 'viewers') {
        find('viewer-save-access').disabled = true;
        refreshViewers().catch(error => { find('viewer-list').textContent = error.message; });
    }
}

async function selectCreateMethod(method) {
    createMethod = method;
    for (const [mode, form] of [['manual','channel'],['genre','genre-channel'],['playlist','playlist-channel']]) {
        find(mode + '-method').setAttribute('aria-pressed', String(method === mode));
        find(form).hidden = method !== mode;
    }
    find('library-field').hidden = method === 'playlist';
    find('channel-name-field').hidden = addingToLineup;
    find('new-channel-logo-field').hidden = addingToLineup;
    find('channel-name-caption').textContent = method === 'manual' ? 'Channel name' : 'Channel name (optional)';
    find('channel').elements.namedItem('name').required = method === 'manual' && !addingToLineup;
    find('create-methods').hidden = addingToLineup;
    find('confirm-manual-channel').hidden = addingToLineup;
    find('apply-lineup-items').hidden = !addingToLineup;
    find('lineup-heading').textContent = addingToLineup ? 'Add programmes to ' + find('detail-channel-name').textContent :
        {manual:'Choose programmes',genre:'Build from a genre',playlist:'Import a playlist'}[method];
    renderWizard();
    if (method === 'manual' && (wizardStep === 1 || addingToLineup)) await catalogue();
    else catalogueRevision++;
    if (method === 'genre') await loadGenres();
    else genreRevision++;
}

async function loadGenres() {
    const revision = ++genreRevision;
    const library = find('libraries').value;
    const select = find('library-genres');
    const button = find('build-genre');
    select.disabled = button.disabled = true;
    select.replaceChildren(new Option(library ? 'Loading genres…' : 'Choose a media library', ''));
    if (!library) return;
    try {
        const genres = await api('/libraries/' + library + '/genres');
        if (revision !== genreRevision) return;
        select.replaceChildren(new Option(genres.length ? 'Choose a genre' : 'No genres available', ''),
            ...genres.map(genre => new Option(genre, genre)));
        select.disabled = !genres.length;
    } catch (error) {
        if (revision !== genreRevision) return;
        select.replaceChildren(new Option('Could not load genres', ''));
        status(error.message);
    }
}

function creationLogo() {
    const file = find('new-channel-logo').files[0];
    return file ? readThumbnail(file) : undefined;
}

async function readThumbnail(file) {
    if (!file || !['image/png', 'image/jpeg', 'image/webp'].includes(file.type) || file.size > 12 * 1024 * 1024) {
        throw new Error('Choose a PNG, JPEG or WebP image of up to 12 MB.');
    }
    const bitmap = await createImageBitmap(file);
    try {
        const scale = Math.min(1, 480 / bitmap.width, 270 / bitmap.height);
        const canvas = document.createElement('canvas');
        canvas.width = Math.max(1, Math.round(bitmap.width * scale));
        canvas.height = Math.max(1, Math.round(bitmap.height * scale));
        canvas.getContext('2d').drawImage(bitmap, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/webp', 0.8);
    } finally {
        bitmap.close();
    }
}

function groupSelection(label, episodes) {
    const row = document.createElement('label');
    row.className = 'check';
    const input = document.createElement('input');
    input.type = 'checkbox';
    visibleGroups.push({ input, episodes });
    input.addEventListener('change', () => {
        for (const item of episodes) {
            if (input.checked) selected.set(item.itemId, item);
            else selected.delete(item.itemId);
        }
        selectionCount();
    });
    row.append(input, document.createTextNode(label));
    return row;
}

function expandable(label, content) {
    const details = document.createElement('details');
    const summary = document.createElement('summary');
    summary.textContent = label;
    details.append(summary);
    details.addEventListener('toggle', async () => {
        if (!details.open || details.childElementCount !== 1) return;
        const loading = document.createElement('p');
        loading.className = 'muted';
        loading.textContent = 'Loading episodes…';
        details.append(loading);
        try {
            const rows = await content(details);
            if (!details.isConnected) return;
            loading.replaceWith(...rows);
            selectionCount();
        } catch (error) {
            if (!details.isConnected) return;
            if (!details.open) {
                loading.remove();
                return;
            }
            loading.textContent = error.message + ' Close and reopen to retry.';
            details.addEventListener('toggle', () => {
                if (!details.open) loading.remove();
            }, { once: true });
        }
    });
    return details;
}

function bulkChoice(details, label, load) {
    const row = document.createElement('div');
    row.className = 'programme-group';
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = label;
    button.setAttribute('aria-label', label + ' · ' + details.querySelector('summary').textContent);
    button.addEventListener('click', action(async () => {
        const revision = selectionRevision;
        button.disabled = true;
        button.textContent = 'Loading…';
        try {
            const episodes = await load();
            if (!row.isConnected || selectionRevision !== revision || find('channel').hidden
                || find('create-panel').hidden || find('workspace').hidden) return;
            for (const item of episodes) selected.set(item.itemId, item);
            selectionCount();
            if (!episodes.length) status('No playable episodes.');
        } finally {
            button.disabled = false;
            button.textContent = label;
        }
    }));
    row.append(details, button);
    return row;
}

function showChoice(library, entry) {
    async function loadShow() {
        if (!tvCache.has(library)) {
            const loading = api('/libraries/' + library + '/tv-tree');
            tvCache.set(library, loading);
            loading.catch(() => tvCache.delete(library));
        }
        return (await tvCache.get(library)).find(item => item.id === entry.id);
    }
    const showDetails = expandable(entry.label, async details => {
        const show = await loadShow();
        if (!details.isConnected) return [];
        if (!show) return [document.createTextNode('No playable episodes.')];
        return show.seasons.map(season => {
            const seasonDetails = expandable(season.number === 0 ? 'Specials' : 'Season ' + season.number,
                () => season.episodes.map(item => groupSelection(item.label, [item])));
            return bulkChoice(seasonDetails, 'Add season', () => season.episodes);
        });
    });
    return bulkChoice(showDetails, 'Add all episodes',
        async () => (await loadShow())?.seasons.flatMap(season => season.episodes) ?? []);
}

function filmChoice(entry) {
    const row = document.createElement('label');
    row.className = 'check';
    const input = document.createElement('input');
    input.type = 'checkbox';
    input.name = 'item';
    input.checked = selected.has(entry.id);
    input.addEventListener('change', () => {
        if (input.checked) selected.set(entry.id, { itemId: entry.id, title: entry.label, durationMs: entry.durationMs });
        else selected.delete(entry.id);
        selectionCount();
    });
    input.disabled = entry.durationMs < 10000 || entry.durationMs > 86400000;
    row.append(input, document.createTextNode(entry.label + ' · ' + (entry.resolution ?? 'Resolution unavailable')));
    return row;
}

const cataloguePageSize = 50;
const artworkCache = new Map();
const artworkObserver = new IntersectionObserver(entries => {
    for (const { target, isIntersecting } of entries) {
        if (!isIntersecting) continue;
        artworkObserver.unobserve(target);
        const id = target.dataset.item;
        if (!artworkCache.has(id)) {
            if (artworkCache.size >= 80) artworkCache.delete(artworkCache.keys().next().value);
            artworkCache.set(id, api('/lab/catalogue-art/' + encodeURIComponent(id)).catch(() => ({})));
        }
        artworkCache.get(id).then(({ artwork }) => {
            if (!artwork || !target.isConnected) return;
            const image = document.createElement('img');
            image.alt = '';
            image.src = artwork;
            target.replaceChildren(image);
        });
    }
}, { root: find('items') });

const tailObserver = new IntersectionObserver(entries => {
    if (entries.some(entry => entry.isIntersecting && entry.target === catalogueState?.tail)) {
        loadMoreTitles(catalogueState);
    }
}, { root: find('items'), rootMargin: '0px 0px 140px 0px' });

async function loadMoreTitles(state) {
    if (!state || state.loading || state.revision !== catalogueRevision) return;
    state.loading = true;
    const { library, kind, query, tail, seen } = state;
    tailObserver.unobserve(tail);
    tail.textContent = kind === 'series' ? 'Loading shows…' : 'Loading titles…';
    try {
        const entries = await api('/libraries/' + library + '/' + kind + '/' + state.offset + query);
        if (state.revision !== catalogueRevision) return;
        const rows = document.createDocumentFragment();
        let added = 0;
        for (const entry of entries) {
            if (seen.has(entry.id)) continue;
            seen.add(entry.id);
            const choice = kind === 'series' ? showChoice(library, entry) : filmChoice(entry);
            if (find('catalogue-grid').checked) {
                const art = node('span', '', 'catalogue-art');
                art.dataset.item = entry.id;
                art.setAttribute('aria-hidden', 'true');
                choice.prepend(art);
                artworkObserver.observe(art);
            }
            rows.append(choice);
            added++;
        }
        tail.before(rows);
        state.offset += cataloguePageSize;
        if (entries.length >= cataloguePageSize && added) {
            tail.textContent = '';
            tailObserver.observe(tail);
        } else if (seen.size) {
            tail.remove();
        } else {
            tail.textContent = kind === 'series' ? 'No matching shows.' : 'No matching titles.';
        }
    } catch (error) {
        if (state.revision !== catalogueRevision) return;
        const retry = document.createElement('button');
        retry.type = 'button';
        retry.textContent = 'Retry';
        retry.onclick = () => loadMoreTitles(state);
        tail.replaceChildren(error.message + ' ', retry);
    } finally {
        state.loading = false;
    }
}

async function catalogue() {
    clearTimeout(searchTimer);
    if (catalogueState) tailObserver.unobserve(catalogueState.tail);
    const revision = ++catalogueRevision;
    const list = find('items');
    for (const artwork of list.querySelectorAll('.catalogue-art')) artworkObserver.unobserve(artwork);
    const library = mediaLibrary ? [...find('libraries').options].find(option => option.value === mediaLibrary) :
        find('libraries').selectedOptions[0];
    const title = find('title-search').value.trim();
    const tail = document.createElement('div');
    tail.setAttribute('role', 'status');
    tail.className = 'catalogue-tail';
    list.replaceChildren(tail);
    list.scrollTop = 0;
    visibleGroups.length = 0;
    if (!library) {
        tail.textContent = 'Choose a media library.';
        return;
    }
    catalogueState = { revision, library: library.value, kind: library.dataset.kind === 'show' ? 'series' : 'movie',
        query: title ? '?' + new URLSearchParams({ title }) : '', tail, offset: 0, seen: new Set() };
    await loadMoreTitles(catalogueState);
}

function action(operation) {
    return async event => {
        event.preventDefault();
        try { await operation(event); }
        catch (error) { status(error.message, 'error'); }
    };
}

find('libraries').addEventListener('change', action(async () => {
    if (createMethod === 'manual') await catalogue();
    else if (createMethod === 'genre') await loadGenres();
}));
find('library-genres').addEventListener('change', event => { find('build-genre').disabled = !event.target.value; });
find('title-search').addEventListener('input', () => {
    catalogueRevision++;
    clearTimeout(searchTimer);
    find('items').textContent = 'Searching…';
    searchTimer = setTimeout(() => catalogue().catch(error => {
        find('items').textContent = error.message;
    }), 250);
});
find('title-search').addEventListener('keydown', event => {
    if (event.key !== 'Enter') return;
    event.preventDefault();
    catalogue().catch(error => status(error.message));
});
find('clear-selection').addEventListener('click', action(async () => {
    selectionRevision++;
    selected.clear();
    selectionCount();
    for (const input of find('items').querySelectorAll('input')) input.checked = false;
}));
for (const id of ['channel-search','channel-sort','channel-filter','channel-origin','channel-category']) {
    find(id).addEventListener('input', () => { channelPage = 0; renderDirectory(); });
}
find('channel-prev').onclick = () => { channelPage--; renderDirectory(); };
find('channel-next').onclick = () => { channelPage++; renderDirectory(); };
find('channel-select-page').onchange = event => {
    for (const row of matchingChannels().slice(channelPage * channelPageSize, (channelPage + 1) * channelPageSize)) {
        if (event.target.checked) channelSelection.add(row.id);
        else channelSelection.delete(row.id);
    }
    renderDirectory();
};
find('channel-back').onclick = () => {
    if (draftModified && !confirm('Discard unsaved channel changes?')) return;
    if (draftModified) draftId = null;
    draftModified = showingChannel = false;
    renderDirectory();
};
find('channel-operation').onchange = action(async event => {
    const user = find('channel-operation-user');
    user.hidden = !['allow','deny'].includes(event.target.value);
    if (!user.hidden) options(user, (await api('/accounts')).map(row => ({ id: row.name, name: row.name })), 'name');
});
find('channel-apply').onclick = action(async event => {
    const ids = [...channelSelection];
    const operation = find('channel-operation').value;
    const name = find('channel-operation-user').value;
    if (operation === 'delete' && !confirm('Delete ' + ids.length + ' selected channels?')) return;
    event.currentTarget.disabled = true;
    try {
        if (operation === 'refresh') {
            const linked = channelRows.filter(row => channelSelection.has(row.id) && row.source);
            let refreshed = 0;
            for (const row of linked) {
                try { await api('/channels/' + row.id + '/refresh', {}); refreshed++; }
                catch { /* Include unsuccessful refreshes in the total. */ }
            }
            status(refreshed + ' refreshed, ' + (linked.length - refreshed) + ' failed, ' + (ids.length - linked.length) + ' without a linked source.');
        } else {
            const { count } = await api('/lab/channels/bulk', { ids, operation, name });
            status('Updated ' + count + (count === 1 ? ' channel.' : ' channels.'), 'success');
        }
        channelSelection.clear();
        await channels();
    } finally { renderDirectory(); }
});
find('channel-rules').addEventListener('input', () => { if (draftId) draftModified = true; });
for (const tab of ['overview','lineup','scheduling','art','access','stats']) find(tab + '-detail-tab').addEventListener('click', () => selectDetail(tab));
for (const mode of ['manual','genre','playlist']) find(mode + '-method').addEventListener('click', action(() => selectCreateMethod(mode)));
find('activity-tab').addEventListener('click', () => switchTab('activity'));
find('viewers-tab').addEventListener('click', () => switchTab('viewers'));
find('manage-viewers').addEventListener('click', () => switchTab('viewers'));
let sharedPreferences;
let preferencesRevision = 0;
async function refreshSharedPreferences() {
    const revision = ++preferencesRevision;
    const name = find('viewer-preferences-name').value;
    sharedPreferences = null;
    renderSharedPreferences();
    if (!name) return;
    const saved = await api('/accounts/' + name + '/channel-preferences');
    if (revision !== preferencesRevision) return;
    const denied = new Set(viewers.find(viewer => viewer.name === name)?.removedChannels ?? []);
    const available = channelRows.filter(row => row.enabled && !denied.has(row.id))
        .sort((a,b) => a.name.localeCompare(b.name));
    const index = new Map(available.map(row => [row.id, row]));
    const order = (saved.order ?? []).map(id => index.get(id)).filter(Boolean);
    const ordered = new Set(order.map(row => row.id));
    sharedPreferences = { name, available, rows: [...order, ...available.filter(row => !ordered.has(row.id))],
        favourites: new Set(saved.favourites ?? []), custom: Boolean(saved.order?.length) };
    renderSharedPreferences();
}

function renderSharedPreferences(focusId, direction) {
    const list = find('viewer-channel-order');
    list.replaceChildren();
    const state = sharedPreferences;
    find('viewer-preferences-save').disabled = !state?.rows.length;
    find('viewer-order-reset').disabled = !state?.custom;
    if (!state) return;
    state.rows.forEach((row, index) => {
        const line = node('li', '', 'preference-row');
        const label = node('label', '', 'check');
        const favourite = node('input');
        favourite.type = 'checkbox';
        favourite.checked = state.favourites.has(row.id);
        favourite.addEventListener('change', () => {
            if (favourite.checked) state.favourites.add(row.id);
            else state.favourites.delete(row.id);
        });
        label.append(favourite, node('span', row.name));
        favourite.setAttribute('aria-label', 'Favourite ' + row.name);
        line.append(label);
        for (const [delta, text] of [[-1,'Up'], [1,'Down']]) {
            const button = node('button',text);
            button.type = 'button';
            button.disabled = index + delta < 0 || index + delta >= state.rows.length;
            button.setAttribute('aria-label', 'Move ' + row.name + ' ' + text.toLowerCase());
            button.addEventListener('click', () => {
                [state.rows[index], state.rows[index + delta]] = [state.rows[index + delta], state.rows[index]];
                state.custom = true;
                renderSharedPreferences(row.id, delta);
            });
            line.append(button);
            if (focusId === row.id && (direction === delta && !button.disabled || direction !== delta && !line.contains(document.activeElement))) {
                queueMicrotask(() => { if (line.isConnected && !button.disabled) button.focus(); });
            }
        }
        list.append(line);
    });
}
find('viewer-preferences-name').addEventListener('change', action(refreshSharedPreferences));
find('viewer-order-reset').addEventListener('click', () => {
    if (!sharedPreferences) return;
    sharedPreferences.rows = [...sharedPreferences.available];
    sharedPreferences.custom = false;
    renderSharedPreferences();
});
find('viewer-preferences').addEventListener('submit', action(async () => {
    const state = sharedPreferences;
    if (!state) return;
    await api('/accounts/' + state.name + '/channel-preferences', {
        favourites: [...state.favourites], order: state.custom ? state.rows.map(row => row.id) : [],
    }, 'PUT');
    status('Shared channel preferences saved.');
}));
find('viewer-grant-name').addEventListener('change', syncViewerGrant);
find('viewer-grant-channel').addEventListener('change', syncViewerGrant);
find('open-channel-schedule').addEventListener('click', event => {
    event.preventDefault();
    scheduleChannelFocus = find('channels').value;
    switchTab('schedule');
});
find('empty-create').addEventListener('click', () => find('create-tab').click());
find('empty-library-setup').addEventListener('click', () => find('open-library-setup').click());

find('view-tab').addEventListener('click', () => switchTab(true));
find('create-tab').addEventListener('click', action(async () => {
    wizardStep = 0;
    addingToLineup = false;
    switchTab(false);
    await selectCreateMethod('manual');
}));
find('schedule-tab').addEventListener('click', () => switchTab('schedule'));
for (const id of ['schedule-zoom','schedule-category']) find(id).onchange = refreshSchedule;
let scheduleSearchTimer;
find('schedule-filter').oninput = () => {
    clearTimeout(scheduleSearchTimer);
    scheduleSearchTimer = setTimeout(refreshSchedule, 250);
};
find('schedule-fullscreen').onclick = action(async () => {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await find('schedule-panel').requestFullscreen();
});
document.addEventListener('fullscreenchange', () => {
    find('schedule-fullscreen').textContent = document.fullscreenElement ? 'Exit full screen' : 'Full screen';
});
find('schedule-now').addEventListener('click', () => {
    const now = new Date();
    showScheduleDay(now, Math.floor(+now / halfHour) * halfHour);
});
function moveSchedule(direction) {
    const scroller = find('schedule-scroll');
    const channelWidth = find('schedule-grid').querySelector('.channel-name')?.offsetWidth ?? 0;
    scroller.scrollBy({ left: direction * (scroller.clientWidth - channelWidth), behavior: 'smooth' });
}
find('schedule-prev').addEventListener('click', () => moveSchedule(-1));
find('schedule-next').addEventListener('click', () => moveSchedule(1));
find('schedule-day').addEventListener('change', event => {
    const value = new Date(event.target.value + 'T00:00:00');
    if (!Number.isFinite(+value)) return;
    showScheduleDay(value);
});
find('add-lineup-items').addEventListener('click', action(async () => {
    if (!draftId) return;
    addingToLineup = true;
    switchTab(false);
    await selectCreateMethod('manual');
    status('Select titles, then choose Add selected to lineup.');
}));
find('refresh-lineup-source').addEventListener('click', action(async event => {
    const id = draftId;
    if (!id || (draftModified && !window.confirm('Replace unsaved lineup changes with the source lineup?'))) return;
    const button = event.currentTarget;
    button.disabled = true;
    try {
        const result = await api('/channels/' + id + '/refresh', {});
        if (find('channels').value === id && !result.unchanged) await refreshChannelView();
        status(result.unchanged ? 'The source lineup has not changed.' :
            result.count + ' titles refreshed. New schedule starts ' + new Date(result.appliesAt).toLocaleString() + '.');
    } finally {
        button.disabled = false;
    }
}));
find('apply-lineup-items').addEventListener('click', () => {
    if (!addingToLineup || !draftId || !selected.size) return;
    const existing = new Set(draft.map(row => row.itemId));
    for (const row of selected.values()) if (!existing.has(row.itemId)) draft.push(row);
    selected.clear();
    selectionCount();
    for (const input of find('items').querySelectorAll('input')) input.checked = false;
    addingToLineup = false;
    find('apply-lineup-items').hidden = true;
    draftModified = true;
    renderLineup();
    selectDetail('lineup');
    switchTab(true, true);
    status('Titles added to the draft. Save the lineup to update the schedule.');
});
find('channel-art').addEventListener('submit', action(async () => {
    const id = find('channels').value;
    if (!id) throw new Error('Select a channel first.');
    const thumbnail = await readThumbnail(find('thumbnail-file').files[0]);
    await api('/channels/' + id + '/options', { thumbnail });
    logoCache.delete(id);
    const channel = channelRows.find(row => row.id === id);
    if (channel) channel.hasArtwork = true;
    if (id === find('channels').value) {
        find('thumbnail-preview').src = thumbnail;
        find('thumbnail-preview').hidden = false;
        find('thumbnail-file').value = '';
    }
    status('Thumbnail saved.');
}));
find('remove-thumbnail').addEventListener('click', action(async () => {
    const id = find('channels').value;
    if (!id) throw new Error('Select a channel first.');
    await api('/channels/' + id + '/options', { thumbnail: '' });
    logoCache.delete(id);
    const channel = channelRows.find(row => row.id === id);
    if (channel) channel.hasArtwork = false;
    if (id === find('channels').value) {
        find('thumbnail-preview').hidden = true;
        find('thumbnail-preview').removeAttribute('src');
    }
    status('Thumbnail removed.');
}));
const weekdays = ['Sunday', 'Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday'];
async function showWeekly() {
    const id = find('channels').value;
    const list = find('weekly-slots');
    list.replaceChildren();
    if (!id) return;
    const slots = await api('/channels/' + id + '/weekly');
    if (find('channels').value !== id) return;
    list.replaceChildren(...slots.map(slot => {
        const time = new Date(slot.minute * 60000).toISOString().slice(11,16);
        const label = weekdays[slot.weekday] + ' ' + time + ' UTC · ' + slot.programmes + ' programmes';
        const row = node('li', '', 'weekly-slot');
        const remove = node('button', 'Remove');
        remove.type = 'button';
        remove.setAttribute('aria-label', 'Remove ' + label);
        remove.addEventListener('click', action(async () => {
            await api('/channels/' + id + '/weekly/' + slot.id, undefined, 'DELETE');
            await showWeekly();
            status('Weekly slot removed.');
        }));
        row.append(node('span', label), remove);
        return row;
    }));
    if (!slots.length) list.append(node('li', 'No weekly slots.'));
}
find('weekly-add').addEventListener('click', action(async () => {
    const id = draftId;
    if (!id || id !== find('channels').value || !draft.length) throw new Error('Choose a channel with a lineup.');
    const time = find('weekly-time').value;
    if (!/^\d{2}:\d{2}$/.test(time)) throw new Error('Enter a weekly start time in UTC.');
    const [hours, minutes] = time.split(':').map(Number);
    await api('/channels/' + id + '/weekly', { weekday: Number(find('weekly-day').value),
        minute: hours * 60 + minutes, lineup: draft });
    await showWeekly();
    status('Weekly slot added.');
}));

find('rename-channel').addEventListener('submit', action(async event => {
    const id = find('channels').value;
    if (!id) return;
    await api('/channels/' + id + '/options', { name: event.currentTarget.elements.name.value });
    await channels();
    selectDetail('overview');
    status('Channel renamed.');
}));
find('channel-rules').elements.startMode.addEventListener('change', event => {
    find('channel-rules').elements.startsAt.required = event.target.value === 'exact';
});
find('channel-rules').addEventListener('submit', action(async event => {
    const id = draftId;
    if (!id || id !== find('channels').value) throw new Error('Select a channel to edit.');
    const form = new FormData(event.currentTarget);
    const starts = form.get('startsAt');
    const order = form.get('order');
    if (form.get('startMode') === 'boundary' && find('planned-lineups').childElementCount &&
        !window.confirm('Replace the upcoming lineup changes with this schedule?')) return;
    const result = await api('/channels/' + id + '/lineup', { lineup: draft, repeat: form.get('repeat') === 'repeat',
        startsAt: starts ? new Date(starts).getTime() : undefined, startMode: form.get('startMode'),
        rules: { episodesPerRun: Number(form.get('episodesPerRun')),
            randomEpisodes: order === 'shuffle', preserveOrder: order === 'manual' },
    });
    draftModified = false;
    await channels();
    status('Lineup saved. New schedule starts ' + new Date(result.appliesAt).toLocaleString() + '.');
}));
find('viewer').addEventListener('submit', action(async event => {
    const form = new FormData(event.currentTarget);
    const { name } = await api('/accounts', { name: form.get('name'), password: form.get('password') });
    find('viewer').reset();
    status('User added with access to all enabled channels.');
    await refreshViewers(name);
}));
find('viewer-grant').addEventListener('submit', action(async event => {
    const form = new FormData(event.currentTarget);
    await api('/channels/' + form.get('channel') + '/access', {
        name: form.get('name'), allowed: form.get('removed') !== 'on',
    });
    status('Channel access saved.');
    await refreshViewers(form.get('name'));
}));
find('access').addEventListener('submit', action(async event => {
    const form = new FormData(event.currentTarget);
    await api('/channels/' + find('channels').value + '/access', {
        name: form.get('name'), allowed: form.get('removed') !== 'on',
    });
    status('Channel access saved.');
}));
find('channel').onsubmit = action(async event => {
    if (wizardStep !== 3 || addingToLineup) return;
    const form = new FormData(event.currentTarget);
    const lineup = [...selected.values()];
    if (!lineup.length) throw new Error('Select at least one programme with a known duration.');
    const channel = await api('/channels', { name: form.get('name'), ...creationSchedule(), lineup, thumbnail: await creationLogo() });
    find('new-channel-logo').value = '';
    find('channel').elements.namedItem('name').value = '';
    selected.clear();
    selectionCount();
    for (const input of find('items').querySelectorAll('input')) input.checked = false;
    await channels();
    if (await selectChannel(channel.id)) {
        selectDetail('lineup');
        switchTab(true, true);
    }
    status('Channel created.');
});

find('genre-channel').onsubmit = action(async event => {
    if (wizardStep !== 3) return;
    const library = find('libraries').selectedOptions[0];
    if (!library) throw new Error('Select a media library to build a genre channel.');
    const genre = new FormData(event.currentTarget).get('genre').trim();
    const name = find('channel').elements.namedItem('name').value.trim();
    const submit = find('build-genre');
    submit.disabled = true;
    status('Building the genre channel…');
    try {
        const channel = await api('/channels/from-genre', { library: library.value, genre, name, ...creationSchedule(), thumbnail: await creationLogo() });
        if (channel.created !== false) find('new-channel-logo').value = '';
        await channels();
        if (await selectChannel(channel.id)) {
            selectDetail('lineup');
            switchTab(true, true);
        }
        status(channel.created === false ? 'This genre already has a channel.' :
            'Created ' + channel.name + ' with ' + channel.count + (library.dataset.kind === 'show' ? ' episodes.' : ' films.'));
    } finally {
        submit.disabled = !find('library-genres').value;
    }
});
find('build-all-genres').addEventListener('click', action(async event => {
    const library = find('libraries').selectedOptions[0];
    if (!library) throw new Error('Select a media library.');
    const button = event.currentTarget;
    button.disabled = true;
    status('Building genre channels…');
    try {
        const result = await api('/channels/from-all-genres', {
            library: library.value, kind: library.dataset.kind, thumbnail: await creationLogo(),
        });
        if (result.created) find('new-channel-logo').value = '';
        await channels();
        status('Created ' + result.created + ' genre channels. ' + result.existing + ' already existed.');
    } finally { button.disabled = false; }
}));
find('playlist-channel').onsubmit = action(async () => {
    if (wizardStep !== 3) return;
    const playlist = find('plex-playlists').value;
    if (!playlist) throw new Error('Choose a Plex playlist.');
    const button = find('import-playlist');
    button.disabled = true;
    try {
        const name = find('channel').elements.namedItem('name').value.trim();
        const channel = await api('/channels/from-playlist', { playlist, name, ...creationSchedule(), thumbnail: await creationLogo() });
        if (channel.created !== false) find('new-channel-logo').value = '';
        await channels();
        if (await selectChannel(channel.id)) {
            selectDetail('lineup');
            switchTab(true, true);
        }

        status(channel.created === false ? 'This playlist already has a channel.' : 'Playlist channel created.');
    } finally {
        button.disabled = false;
    }
});

let libraries = [];
let configuredLibraries = [];
function setLibraries(rows) {
    const picker = find('libraries');
    const previous = picker.value;
    libraries = rows;
    options(picker, rows, 'label');
    rows.forEach((library, index) => { picker.options[index].dataset.kind = library.kind; });
    if (rows.some(row => row.id === previous)) picker.value = previous;
}
function node(tag, value, className) {
    const element = document.createElement(tag);
    element.textContent = value;
    if (className) element.className = className;
    return element;
}

function valuesList(id, entries) {
    find(id).replaceChildren(...entries.flatMap(([name, value]) => [node('dt', name), node('dd', value)]));
}

let dashboardLoading = false;
async function refreshDashboard() {
    if (dashboardLoading) return;
    dashboardLoading = true;
    try {
        const [runtime, activity, users] = await Promise.allSettled([
            api('/lab/status'), api('/lab/playback'), api('/accounts'),
        ]);
        const sessions = activity.value ?? [];
        const active = sessions.filter(row => row.delivering);
        const servers = runtime.value?.servers ?? [];
        const metrics = [
            ['Total channels', channelRows.length], ['Enabled channels', channelRows.filter(row => row.enabled).length],
            ['Active users', activity.status === 'fulfilled' ? new Set(active.map(row => row.viewer)).size : 'Unavailable'],
            ['Media servers', runtime.status === 'fulfilled' ? servers.length : 'Unavailable'],
        ];
        find('dashboard-metrics').replaceChildren(...metrics.map(([label, value]) => {
            const card = node('div', '', 'metric-card');
            card.append(node('span', label, 'muted'), node('strong', value));
            return card;
        }));
        valuesList('dashboard-playback', activity.status === 'fulfilled' ? [
            ['Active playback sessions', active.length],
            ['Playing original', active.filter(row => row.mode === 'Original').length],
            ['Transcoding', active.filter(row => row.mode === 'Transcode').length],
            ['Aggregate bitrate', (active.reduce((sum, row) => sum + (row.bitsPerSecond || 0), 0) / 1e6).toFixed(1) + ' Mb/s'],
        ] : [['Playback', 'Unavailable']]);
        const recent = (users.value ?? []).filter(row => row.lastWatched)
            .sort((a, b) => b.lastWatched.at - a.lastWatched.at).slice(0, 5);
        find('dashboard-recent').replaceChildren(...(recent.length ? recent.map(row => node('p',
            row.name + ' · ' + row.lastWatched.title + ' · ' + new Date(row.lastWatched.at).toLocaleString('en-GB'))) :
            [node('p', users.status === 'fulfilled' ? 'No recorded playback.' : 'Viewing history unavailable.', 'muted')]));
        const health = (id, origins) => find(id).replaceChildren(...(servers.length ? servers.map(row =>
            node('p', [row.name, row.provider === 'plex' ? 'Plex' : 'Jellyfin', row.connected ? 'Connected' : 'Unreachable',
                origins ? row.origin : ''].filter(Boolean).join(' · '))) : [node('p', 'Server status unavailable.', 'muted')]));
        health('dashboard-servers', false);
        health('server-details', true);
        find('sidebar-server').textContent = runtime.value ? 'ChannelCast online' : 'Server status unavailable';
        find('sidebar-version').textContent = runtime.value?.version ? 'Version ' + runtime.value.version : '';
        const config = runtime.value;
        const errors = config?.upstreamErrors ?? [];
        find('dashboard-errors').textContent = !config ? 'Connection history unavailable.' : !errors.length ?
            'No media connection errors since startup.' : 'Latest media connection error · ' +
            new Date(errors.at(-1).at).toLocaleString('en-GB');
        find('activity-history').replaceChildren(...(recent.length ? recent.map(row => node('li',
            row.name + ' · ' + row.lastWatched.title + ' · ' + new Date(row.lastWatched.at).toLocaleString('en-GB'))) :
            [node('li', users.status === 'fulfilled' ? 'No recorded playback.' : 'Viewing history unavailable.')]));
        find('activity-errors').replaceChildren(...(errors.length ? [...errors].reverse().map(row => node('li',
            new Date(row.at).toLocaleString('en-GB') + ' · Media server request failed')) :
            [node('li', config ? 'No recorded connection errors.' : 'Connection history unavailable.')]));
        valuesList('runtime-settings', config ? [
            ['Running since', new Date(config.startedAt).toLocaleString('en-GB')],
            ['Concurrent streams', config.maxStreams ?? 'Unlimited'],
            ['Bandwidth limit', config.bandwidthBps ? (config.bandwidthBps / 1e6).toFixed(1) + ' Mb/s' : 'Unlimited'],
            ['Idle timeout', config.sessionIdleMs / 1000 + ' seconds'], ['LAN access', config.lanViewer ? 'Enabled' : 'Disabled'],
            ['Public address', config.publicOrigin ?? 'Unconfigured'],
        ] : [['Configuration', 'Unavailable']]);
    } finally { dashboardLoading = false; }
}

function renderMediaLibraries() {
    find('media-libraries').replaceChildren(...libraries.map(library => {
        const button = node('button', '', 'metric-card');
        button.type = 'button';
        button.append(node('strong', library.label), node('span', library.kind === 'show' ? 'TV programmes' : 'Films', 'muted'));
        button.onclick = action(async () => {
            mediaLibrary = library.id;
            find('media-title').textContent = library.label;
            find('media-browser').append(find('programme-picker'));
            find('media-browser').hidden = false;
            await catalogue();
        });
        return button;
    }));
    if (!libraries.length) find('media-libraries').textContent = 'No connected film or TV libraries.';
}

function creationSchedule() {
    const order = find('wizard-order').value;
    const start = find('wizard-start');
    return { anchor: start.value ? +new Date(start.value) : Date.now(), repeat: find('wizard-repeat').value === 'repeat',
        rules: { randomEpisodes: order === 'shuffle', preserveOrder: order === 'manual',
            episodesPerRun: Number(find('wizard-run').value) } };
}

function renderWizard() {
    const standard = !addingToLineup;
    find('wizard-steps').hidden = find('wizard-controls').hidden = !standard;
    [...find('wizard-steps').children].forEach((step, index) => {
        if (index === wizardStep) step.setAttribute('aria-current', 'step');
        else step.removeAttribute('aria-current');
    });
    document.querySelector('.create-fields').hidden = standard && wizardStep > 1;
    find('channel-name-field').hidden = find('new-channel-logo-field').hidden = !standard || wizardStep !== 0;
    find('library-field').hidden = createMethod === 'playlist' || (standard && wizardStep !== 1);
    find('create-methods').hidden = !standard || wizardStep !== 0;
    for (const [mode, id] of [['manual','channel'],['genre','genre-channel'],['playlist','playlist-channel']]) {
        find(id).hidden = mode !== createMethod || (standard && wizardStep !== 1);
    }
    for (const id of ['confirm-manual-channel','build-genre','import-playlist']) find(id).hidden = true;
    find('wizard-scheduling').hidden = !standard || wizardStep !== 2;
    find('wizard-review').hidden = !standard || wizardStep !== 3;
    find('wizard-back').hidden = wizardStep === 0;
    find('wizard-next').textContent = wizardStep === 3 ? 'Create channel' : 'Continue';
    if (standard && wizardStep === 3) {
        const schedule = creationSchedule();
        const duration = [...selected.values()].reduce((total, item) => total + item.durationMs, 0);
        const source = find(createMethod === 'genre' ? 'library-genres' : 'plex-playlists').selectedOptions[0]?.textContent;
        find('wizard-preview').replaceChildren(
            node('p', createMethod === 'manual' ? selected.size + ' programmes · ' + Math.round(duration / 60000) + ' min per cycle' :
                'Source · ' + (source ?? 'Unavailable')),
            node('p', (find('wizard-start').value ? new Date(schedule.anchor).toLocaleString('en-GB') : 'Starts on creation') +
                ' · ' + find('wizard-order').selectedOptions[0].textContent + ' · ' + find('wizard-repeat').selectedOptions[0].textContent),
            ...(createMethod === 'manual' ? [...selected.values()].slice(0, 6).map(item => node('div', item.title)) : [])
        );
    }
}

find('wizard-back').onclick = () => { wizardStep--; renderWizard(); };
find('wizard-next').onclick = action(async event => {
    const name = find('channel').elements.namedItem('name');
    if (wizardStep === 0 && (!name.reportValidity() || (createMethod === 'manual' && !name.value.trim()))) {
        status('Enter a channel name.', 'error');
        return;
    }
    if (wizardStep === 1 && !({ manual: selected.size, genre: find('library-genres').value,
        playlist: find('plex-playlists').value })[createMethod]) throw new Error('Choose content for the channel first.');
    if (wizardStep === 2 && !find('wizard-run').reportValidity()) return;
    if (wizardStep === 3) {
        const form = find({ manual: 'channel', genre: 'genre-channel', playlist: 'playlist-channel' }[createMethod]);
        event.currentTarget.disabled = true;
        try { await form.onsubmit({ currentTarget: form, preventDefault() {} }); }
        finally { find('wizard-next').disabled = false; }
        return;
    }
    wizardStep++;
    if (wizardStep === 1) await selectCreateMethod(createMethod);
    else renderWizard();
});

for (const page of ['dashboard','media','servers','settings']) find(page + '-tab').onclick = () => switchTab(page);
for (const [id, target] of [['dashboard-activity','activity-tab'],['dashboard-guide','schedule-tab'],
    ['dashboard-create','create-tab'],['media-setup','open-library-setup']]) find(id).onclick = () => find(target).click();
find('refresh-media-servers').onclick = refreshDashboard;
find('dashboard-update-check').onclick = action(async () => {
    find('dashboard-update').textContent = 'Checking…';
    try {
        const update = await api('/lab/update');
        find('dashboard-update').textContent = update.available == null ? 'Update information unavailable.' :
            update.available ? 'Version ' + update.latest + ' is available.' : 'You are on the latest stable version.';
    } catch { find('dashboard-update').textContent = 'Update information unavailable.'; }
});
const navPaths = {
    dashboard: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
    channels: 'M3 7h18v14H3z M8 3l4 4 4-4',
    guide: 'M3 5h18v16H3z M3 10h18 M8 3v4 M16 3v4 M8 14h2 M14 14h2 M8 17h2 M14 17h2',
    library: 'M4 4v16 M9 4v16 M14 5l5 15',
    users: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0 M22 21v-2a4 4 0 0 0-4-4 M17 3a4 4 0 0 1 0 8',
    activity: 'M2 12h5l3-7 4 14 3-7h5',
    servers: 'M3 4h18v6H3z M3 14h18v6H3z M6 7h1 M6 17h1',
    settings: 'M3 6h18 M3 12h18 M3 18h18 M8 4v4 M16 10v4 M10 16v4',
    menu: 'M3 6h18 M3 12h18 M3 18h18',
};
for (const button of document.querySelectorAll('[data-icon]')) {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    const path = document.createElementNS(ns, 'path');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'nav-icon');
    svg.setAttribute('aria-hidden', 'true');
    path.setAttribute('d', navPaths[button.dataset.icon]);
    svg.append(path);
    if (!button.hasAttribute('aria-label')) {
        const label = button.textContent;
        button.setAttribute('aria-label', label);
        button.replaceChildren(node('span', label, 'nav-label'));
    }
    button.prepend(svg);
}
const compactNavigation = matchMedia('(max-width:720px)');
const syncNavigation = () => find('sidebar-toggle').setAttribute('aria-expanded', String(compactNavigation.matches ?
    document.body.classList.contains('sidebar-expanded') : !document.body.classList.contains('sidebar-collapsed')));
compactNavigation.addEventListener('change', syncNavigation);
find('sidebar-toggle').onclick = () => {
    document.body.classList.toggle(compactNavigation.matches ? 'sidebar-expanded' : 'sidebar-collapsed');
    syncNavigation();
};
syncNavigation();
find('catalogue-grid').onchange = action(async event => {
    find('items').classList.toggle('grid-view', event.target.checked);
    await catalogue();
});
find('select-matches').onclick = action(async event => {
    const state = catalogueState;
    if (!state || state.revision !== catalogueRevision) return;
    const button = event.currentTarget;
    const matches = new Map();
    button.disabled = true;
    const revision = selectionRevision;
    try {
        const { library, kind, query } = state;
        const entries = [];
        for (let offset = 0; offset <= 1000; offset += cataloguePageSize) {
            const page = await api('/libraries/' + library + '/' + kind + '/' + offset + query);
            if (state.revision !== catalogueRevision || revision !== selectionRevision) return;
            entries.push(...page);
            if (entries.length > 1000) throw new Error('Refine your search to select 1,000 matching titles or fewer.');
            if (page.length < cataloguePageSize) break;
        }
        if (kind === 'series') {
            const ids = new Set(entries.map(row => row.id));
            const tree = await (tvCache.get(library) ?? api('/libraries/' + library + '/tv-tree'));
            for (const show of tree) if (ids.has(show.id)) {
                for (const season of show.seasons) for (const episode of season.episodes) matches.set(episode.itemId, episode);
            }
        } else {
            for (const row of entries) if (row.durationMs >= 10000 && row.durationMs <= 86400000) {
                matches.set(row.id, { itemId: row.id, title: row.label, durationMs: row.durationMs });
            }
        }
        if (state.revision !== catalogueRevision || revision !== selectionRevision) return;
        if (new Set([...selected.keys(), ...matches.keys()]).size > 1000) throw new Error('A channel can contain up to 1,000 programmes. Refine your selection.');
        for (const [id, row] of matches) selected.set(id, row);
        selectionCount();
        await catalogue();
    } finally { button.disabled = false; }
});
const setupForm = find('library-setup-form');
const selectedLibraries = () => [...find('setup-libraries').querySelectorAll('input:checked')].map(input => input.value);
let setupPlan;

function updateSetupCount() {
    const count = selectedLibraries().length;
    find('setup-count').textContent = count + (count === 1 ? ' library selected' : ' libraries selected');
    find('confirm-library-setup').disabled = setupPlan
        ? !find('setup-candidates').querySelector('input:checked') : count === 0;
}

function showLibrarySetup(open) {
    find('library-setup').hidden = !open;
    find('workspace').hidden = open;
    find('channel-tabs').hidden = open;
    find('auto-build-tab').hidden = open;
    setupPlan = null;
    find('setup-plan').hidden = true;
    find('scan-libraries-again').hidden = true;
    find('confirm-library-setup').textContent = 'Scan libraries';
    if (!open) {
        switchTab(activePage, true);
        return;
    }
    find('page-title').textContent = 'Library setup';
    const configured = new Set(configuredLibraries);
    find('setup-libraries').replaceChildren(...libraries.map(library => {
        const label = document.createElement('label');
        label.className = 'check';
        const input = document.createElement('input');
        input.type = 'checkbox';
        input.value = library.id;
        input.checked = configured.has(library.id);
        label.classList.add('library-choice');
        const name = document.createElement('span');
        name.textContent = library.label;
        const kind = document.createElement('span');
        kind.className = 'library-kind';
        kind.textContent = library.kind === 'show' ? 'TV' : 'Films';
        label.append(input, name, kind);
        return label;
    }));
    if (!libraries.length) find('setup-libraries').textContent = 'No film or TV libraries are available.';
    updateSetupCount();
    (find('setup-libraries').querySelector('input') ?? find('close-library-setup')).focus();
}

setupForm.addEventListener('change', event => {
    if (find('setup-libraries').contains(event.target)) {
        setupPlan = null;
        find('setup-plan').hidden = true;
        find('scan-libraries-again').hidden = true;
        find('confirm-library-setup').textContent = 'Scan libraries';
    }
    updateSetupCount();
});
const openAutoBuild = action(async () => {
    setLibraries(await api('/libraries'));
    showLibrarySetup(true);
    status('Choose the libraries to use for automatic channels.');
});
find('open-library-setup').addEventListener('click', openAutoBuild);
find('auto-build-tab').addEventListener('click', openAutoBuild);
find('close-library-setup').addEventListener('click', () => showLibrarySetup(false));
find('scan-libraries-again').addEventListener('click', () => {
    setupPlan = null;
    find('setup-plan').hidden = true;
    find('scan-libraries-again').hidden = true;
    find('confirm-library-setup').textContent = 'Scan libraries';
    updateSetupCount();
    setupForm.requestSubmit();
});
setupForm.addEventListener('submit', action(async () => {
    const selection = selectedLibraries();
    if (!selection.length) return;
    const submit = find('confirm-library-setup');
    const choices = find('setup-choices');
    const close = find('close-library-setup');
    submit.disabled = choices.disabled = close.disabled = true;
    status('Reading library metadata and building channels…');
    try {
        if (!setupPlan) {
            const plan = await api('/setup/channels', { libraries: selection, preview: true });
            setupPlan = plan;
            const list = find('setup-candidates');
            list.replaceChildren();
            for (const category of ['Smart channels', 'Film genres', 'TV genres', 'Plex playlists', 'Collections', 'Networks']) {
                const entries = plan.channels.filter(row => row.category === category);
                if (!entries.length) continue;
                const group = node('fieldset');
                group.append(node('legend', category));
                for (const entry of entries) {
                    const choice = node('label', '', 'check');
                    const input = node('input');
                    input.type = 'checkbox';
                    input.value = entry.key;
                    input.checked = entry.selected;
                    choice.append(input, node('span', entry.name + ' · ' + entry.titles +
                        (category === 'Plex playlists' ? ' titles' : entry.films ? ' films' : ' TV series')));
                    group.append(choice);
                }
                list.append(group);
            }
            find('setup-plan').hidden = false;
            find('scan-libraries-again').hidden = false;
            submit.textContent = 'Build selected channels';
            status('Review your suggested channels before creating them.' +
                (plan.unavailable.length ? ' Some linked lists were unavailable for ' + plan.unavailable.join(', ') + '.' : ''));
            return;
        }
        const keys = [...find('setup-candidates').querySelectorAll('input:checked')].map(input => input.value);
        const result = await api('/setup/channels', { plan: setupPlan.id, keys });
        configuredLibraries = [...new Set([...configuredLibraries, ...selection])];
        find('libraries').value = selection[0];
        showLibrarySetup(false);
        switchTab(true, true);
        await channels();
        const empty = result.empty.length ? ' No matching titles in ' + result.empty.join(', ') + '.' : '';
        status('Created ' + result.created + ' channels and started their schedules. ' +
            result.existing + ' channels already existed.' + empty);
    } finally {
        choices.disabled = close.disabled = false;
        updateSetupCount();
    }
}));

try {
    const ticket = location.hash.slice(1);
    history.replaceState(null, '', '/admin/');
    if (!ticket) throw new Error('Open the portal using the Admin portal button in JellyCast.');
    token = (await api('/lab/admin-exchange', { ticket })).token;
    await channels();
    find('workspace').hidden = false;
    find('channel-tabs').hidden = false;
    switchTab('dashboard');
    setInterval(() => {
        if (activePage === 'dashboard' && !find('workspace').hidden) refreshDashboard();
        refreshPlayback();
    }, 5000);
    status('');
    find('import-playlist').disabled = true;
    api('/plex/playlists').then(rows => {
        options(find('plex-playlists'), rows, 'label');
        if (!rows.length) find('plex-playlists').add(new Option('No Plex video playlists available', ''));
        find('import-playlist').disabled = !rows.length;
    }).catch(() => find('plex-playlists').add(new Option('Could not load Plex playlists', '')));
    const [setup, libraryRows] = await Promise.all([api('/setup/channels'), api('/libraries')]);
    configuredLibraries = setup.libraries;
    setLibraries(libraryRows);
    if (activePage === 'media') renderMediaLibraries();
    if (!find('create-panel').hidden) {
        if (createMethod === 'manual') await catalogue();
        else if (createMethod === 'genre') await loadGenres();
    }
    if (setup.needed && libraries.length) {
        showLibrarySetup(true);
        status('Choose the libraries to use for your first schedule.');
    }
} catch (error) {
    status(error.message, 'error');
}

