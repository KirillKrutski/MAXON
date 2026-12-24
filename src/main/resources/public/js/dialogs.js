const paths = {
    search:'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0Zm-2 5.5 5 5',
    gear:'M10 2h4l.8 2.5 2 .9 2.4-1.1 2.1 3.5-2 2 .3 2.2-.3 2.2 2 2-2.1 3.5-2.4-1.1-2 .9L14 22h-4l-.8-2.5-2-.9-2.4 1.1-2.1-3.5 2-2L4.4 12l.3-2.2-2-2 2.1-3.5 2.4 1.1 2-.9ZM15.5 12a3.5 3.5 0 1 1-7 0 3.5 3.5 0 1 1 7 0Z',
    person:'M16 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM4 21a8 7 0 0 1 16 0',
    group:'M13 8a4 4 0 1 1-8 0 4 4 0 1 1 8 0ZM2 20a7 6 0 0 1 14 0m0-16c5 1 5 7 0 8m2 3q4 1 4 5',
    star:'m12 2 3 6.4 7 1-5 5 1.2 7-6.2-3.3L5.8 21.4l1.2-7-5-5 7-1Z',
    camera:'M8 6l2-3h4l2 3h3q3 0 3 3v8q0 3-3 3H5q-3 0-3-3V9q0-3 3-3Zm8 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0Z',
    key:'M10 12a6 6 0 1 1 2 2l-7 7H2v-4h3v-2h2Z',
    logout:'M10 3H5q-2 0-2 2v14q0 2 2 2h5m5-15 6 6-6 6M8 12h13',
    pin:'m14 3 7 7-3 1-4 4v5L4 10h5l4-4ZM9 15l-6 6',
    back:'m15 5-7 7 7 7', close:'M6 6l12 12M6 18 18 6',
    up:'m6 15 6-6 6 6', down:'m6 9 6 6 6-6',
    send:'m3 4 18 8-18 8 3-8Zm3 8h15',
    more:'M5 12h.1m6.9 0h.1m6.9 0h.1',
    tick:'m4 12 5 5L20 6'
};
function icon(key) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg','svg');
    svg.setAttribute('viewBox','0 0 24 24');
    svg.setAttribute('aria-hidden','true');
    svg.setAttribute('class','ico i-' + key);
    const path = document.createElementNS(svg.namespaceURI,'path');
    path.setAttribute('d',paths[key]);
    svg.append(path);
    return svg;
}
document.querySelectorAll('[data-icon]').forEach(n => n.append(icon(n.dataset.icon)));

let toastTimer;
function notifyUser(text) {
    const box = byId('toast');
    box.textContent = text;
    box.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => box.hidden = true, 3300);
}

function askUser(question, label, withInput = false) {
    const dialog = byId('ask');
    const input = dialog.querySelector('input');
    dialog.querySelector('h3').textContent = question;
    dialog.querySelector('.primary').textContent = label;
    input.hidden = !withInput;
    input.required = withInput;
    input.value = '';
    dialog.returnValue = '';
    dialog.showModal();
    if (withInput) input.focus();
    return new Promise(resolve => {
        dialog.onclose = () => resolve(dialog.returnValue === 'ok' && (withInput ? input.value.trim() : true));
    });
}
document.addEventListener('click', event => {
    document.querySelectorAll('details.popup[open]').forEach(details => {
        if (!details.contains(event.target) || event.target.closest('button')) details.open = false;
    });
});
document.addEventListener('keydown', event => {
    if (event.key !== 'Escape') return;
    document.querySelectorAll('details.popup[open]').forEach(d => d.open = false);
    hideCreateGroupModal();
    hideChangePasswordModal();
    hideFind();
});

const sidebarSearch = byId('userSearch');
const drafts = new Map();
let activeTab = 'dialogs';
let dialogs = [], contacts = [], dialogVersion = 0, lastListKey;
let searchTimer, dialogTimer;
const lower = value => String(value || '').toLocaleLowerCase('ru');
const queryText = () => lower(sidebarSearch.value.trim());
const filterByName = row => [row.name, row.username].some(value => lower(value).includes(queryText()));

function avatar(item) {
    const text = item.name || item.username || '?';
    const letters = (text.match(/[\p{L}\p{N}]+/gu) || ['?']).slice(0,2).map(w => [...w][0]).join('').toUpperCase();
    const node = el('span', 'avatar-shell tone-' + (Math.abs(item.userId || item.id || 0) % 6), letters);
    const url = item.avatar || item.profileImageUrl;
    if (url && url !== '/images/default-avatar.png') {
        const image = el('img','');
        image.alt = '';
        image.src = url;
        image.onerror = () => image.remove();
        node.append(image);
    }
    if (item.isGroup) node.append(icon('group'));
    else if (item.online || item.isOnline) node.classList.add('online');
    if (item.premium && !item.isGroup) node.classList.add('is-premium');
    return node;
}

function dayLabel(value, includeTime = false) {
    const date = new Date(value);
    const today = new Date(), yesterday = new Date();
    yesterday.setDate(today.getDate()-1);
    if (date.toDateString() === today.toDateString()) {
        return includeTime ? date.toLocaleTimeString('ru-RU',{hour:'2-digit',minute:'2-digit'}) : 'Сегодня';
    }
    if (date.toDateString() === yesterday.toDateString()) return 'Вчера';
    return date.toLocaleDateString('ru-RU', {day:'numeric', month:'short', year:date.getFullYear() !== today.getFullYear() ? 'numeric' : undefined});
}

function presence(info) {
    if (info.isGroup) return 'Участников: ' + info.count;
    return info.online || info.isOnline ? 'В сети' : 'Был(а) ' + formatLastSeen(info.lastSeen);
}

function setBadge(id, count) {
    const badge = byId(id);
    badge.hidden = !count;
    badge.textContent = count > 99 ? '99+' : count;
}

function renderLists(force = false) {
    const key = JSON.stringify([activeTab,queryText(),currentChat?.id,dialogs,contacts,Array.from(drafts)]);
    if (!force && key === lastListKey) return;
    lastListKey = key;
    const friends = activeTab === 'contacts';
    const groups = activeTab === 'groups';
    const list = byId(friends ? 'contactsList' : groups ? 'groupChatsList' : 'dialogList');
    for (const id of ['dialogList','groupChatsList','contactsList']) byId(id).hidden = byId(id) !== list;
    byId('newGroup').hidden = !groups || !!queryText();
    byId('requests').hidden = !friends || !Number(byId('requestTotal').textContent) || !!queryText();
    setBadge('unreadTotal', dialogs.reduce((sum,d) => sum+d.unread,0));
    const data = (friends ? contacts : dialogs.filter(d => !groups || d.isGroup)).filter(filterByName);
    if (friends) data.sort((a,b) => a.username.localeCompare(b.username,'ru',{sensitivity:'base'}));
    const focus = document.activeElement?.dataset.row;
    list.replaceChildren();
    for (const item of data) {
        const row = el('div','chat-row');
        const selected = friends ? currentChat?.userId === item.id : currentChat?.id === item.id;
        row.classList.toggle('selected', selected);
        const pic = action('portrait-btn','', () => item.isGroup ? openChat(item) : openProfile(friends ? item.id : item.userId));
        pic.title = item.isGroup ? 'Открыть группу' : 'Профиль';
        pic.append(avatar(item));
        const main = action('row-main','', () => {
            if (friends) startChat(item.id,item.username);
            else openChat(item);
        });
        main.dataset.row = activeTab + item.id;
        if (selected) main.setAttribute('aria-current','true');
        const top = el('span','row-top');
        top.append(el('strong','',item.name || item.username));
        const sub = el('span','row-sub');
        if (friends) {
            sub.append(el('span','summary-text',presence(item)));
        } else {
            const time = el('time','',dayLabel(item.time,true));
            if (item.mine) time.prepend(icon('tick'));
            top.append(time);
            const summary = el('span','summary-text');
            const draft = drafts.get(item.id);
            if (draft) summary.append(el('b','draft','Черновик: '));
            else if (item.mine || (item.isGroup && item.author)) summary.append(el('b','',item.mine ? 'Вы: ' : item.author + ': '));
            summary.append(document.createTextNode(draft || item.preview || 'Вложение'));
            sub.append(summary);
            if (item.pinned) sub.append(icon('pin'));
            if (item.unread) sub.append(el('span','badge',item.unread > 99 ? '99+' : item.unread));
        }
        main.append(top, sub);
        row.append(pic, main);
        list.append(row);
        if (focus === main.dataset.row) main.focus({preventScroll:true});
    }
    if (!data.length && !queryText()) {
        const empty = el('div','empty-list',friends ? 'Введите имя в поиске, чтобы добавить друга' : groups ? 'Групп пока нет' : 'Здесь появятся ваши переписки');
        if (!friends && !groups) empty.append(action('text-link','Открыть список друзей',newDialog));
        list.append(empty);
    } else if (!data.length && (groups || queryText().length < 2)) {
        list.append(el('div','empty-list',groups ? 'Группы не найдены' : 'Введите хотя бы два символа'));
    }
}

function showContactsTab(tab) {
    activeTab = tab;
    sidebarSearch.value = '';
    byId('people').hidden = true;
    const [placeholder,title,hint] = {
        dialogs:['Поиск чатов и людей','Выберите диалог','Откройте чат слева или найдите собеседника через поиск'],
        groups:['Поиск групп','Выберите группу','Откройте группу из списка или создайте новую'],
        contacts:['Поиск людей','Выберите друга','Нажмите на имя, чтобы написать, или на фото, чтобы открыть профиль']
    }[tab];
    sidebarSearch.placeholder = placeholder;
    sidebarSearch.setAttribute('aria-label',placeholder);
    byId('welcomeTitle').textContent = title;
    byId('welcomeHint').textContent = hint;
    document.querySelectorAll('.tabs button').forEach(button => button.setAttribute('aria-pressed',String(button.dataset.tab === tab)));
    document.querySelector('.list-scroll').scrollTop = 0;
    renderLists();
    if (tab === 'contacts') loadContacts();
    else loadDialogs();
}
function newDialog() {
    showContactsTab('contacts');
    sidebarSearch.focus();
}

sidebarSearch.addEventListener('input', () => {
    clearTimeout(searchTimer);
    byId('people').hidden = true;
    renderLists();
    const query = queryText();
    if (activeTab === 'groups' || query.length < 2) return;
    searchTimer = setTimeout(async () => {
        try {
            const response = await fetch('/api/users/search?q=' + encodeURIComponent(query));
            if (!response.ok) throw new Error();
            const users = await response.json();
            if (query !== queryText() || activeTab === 'groups') return;
            const target = byId('searchResults');
            target.replaceChildren();
            const shown = (activeTab === 'contacts' ? contacts : dialogs.filter(d=>!d.isGroup))
                .filter(filterByName).map(d => d.userId || d.id);
            for (const user of users.filter(u => !shown.includes(u.id))) {
                const row = el('div','chat-row');
                const person = action('person-link', user.username, () => openProfile(user.id));
                person.prepend(avatar(user));
                const friend = contacts.some(c => c.id === user.id);
                const button = friend ? action('text-link','Написать', () => startChat(user.id,user.username)) :
                    action('text-link','Добавить', () => sendFriendRequest(user.id));
                row.append(person,button);
                target.append(row);
            }
            if (!target.childElementCount && !shown.length) target.append(el('div','empty-list','Ничего не найдено'));
            byId('people').hidden = !target.childElementCount;
        } catch { notifyUser('Не удалось выполнить поиск'); }
    },230);
});

async function loadDialogs() {
    if (!currentUser) return;
    const version = ++dialogVersion;
    try {
        const response = await fetch('/api/dialogs');
        if (response.status === 401) return location.replace('/');
        if (!response.ok) throw new Error();
        const data = await response.json();
        if (version !== dialogVersion) return;
        dialogs = data.map(d => ({...d, isPrivate:!d.isGroup}));
        byId('listError').hidden = true;
        const selected = dialogs.find(d => d.id === currentChat?.id);
        if (selected) {
            Object.assign(currentChat, selected);
            updateChatHeader();
        }
        renderLists();
        markVisible();
    } catch {
        byId('listError').hidden = false;
        byId('listError').textContent = 'Не удалось обновить диалоги. Повторяем…';
    }
}

function updateChatHeader() {
    const chat = currentChat;
    if (!chat) return;
    byId('chatTitle').textContent = chat.name;
    const info = byId('chatParticipants');
    info.textContent = presence(chat);
    info.classList.toggle('status-online', !!chat.online);
    const face = byId('chatAvatar');
    const key = JSON.stringify([chat.id,chat.name,chat.online,chat.avatar,chat.profileImageUrl]);
    if (face.dataset.key !== key) {
        face.replaceChildren(avatar(chat));
        face.dataset.key = key;
    }
    byId('chatInfo').onclick = chat.isGroup ? () => openGroupMembers(chat.id) : () => openProfile(chat.userId);
    document.querySelectorAll('#privateTools .personal').forEach(b => b.hidden = !!chat.isGroup);
    byId('removeFriend').hidden = !contacts.some(c=>c.id === chat.userId);
    byId('pinChat').textContent = chat.pinned ? 'Открепить диалог' : 'Закрепить диалог' + (premiumActive() ? '' : ' · Premium');
}

function premiumActive() { return byId('premiumButton').dataset.active === 'true'; }

async function togglePin() {
    if (!premiumActive()) return openPremium();
    try {
        await change('/api/dialogs/' + currentChat.id + '/pin',{method:'POST',body:new URLSearchParams({pinned:!currentChat.pinned})});
        await loadDialogs();
    } catch { notifyUser('Не удалось изменить закрепление'); }
}

const atEnd = () => historyBox.scrollHeight - historyBox.clientHeight - historyBox.scrollTop < 50;
let marking = false;
async function markVisible() {
    if (document.hidden || !document.hasFocus() || !currentChat || marking || !atEnd()) return;
    const row = historyBox.lastElementChild?.message;
    const dialog = dialogs.find(d => d.id === currentChat.id);
    if (!row || !dialog?.unread || row.id !== dialog.lastId) return;
    marking = true;
    try {
        await change('/api/dialogs/'+dialog.id+'/read', {method:'POST',body:new URLSearchParams({lastId:row.id})});
        dialog.unread = 0;
        renderLists();
    } catch { /* Следующий опрос повторит подтверждение. */ }
    finally { marking = false; }
}

function onScrollHistory() {
    byId('toBottom').hidden = atEnd();
    markVisible();
}
historyBox.addEventListener('scroll', onScrollHistory);
window.addEventListener('focus', markVisible);
byId('toBottom').onclick = () => { historyBox.scrollTop = historyBox.scrollHeight; };
document.addEventListener('visibilitychange', () => {
    if (!document.hidden) { loadDialogs(); markVisible(); }
});

function resizeInput() {
    composer.style.height = 'auto';
    composer.style.height = Math.min(128, composer.scrollHeight) + 'px';
}
composer.addEventListener('input',resizeInput);
function keepDraft() {
    if (!currentChat || sending) return;
    if (composer.value.trim()) drafts.set(currentChat.id,composer.value);
    else drafts.delete(currentChat.id);
}

let found = [], position = 0;
function findInChat() {
    byId('findBar').hidden = false;
    byId('findText').focus();
}
function hideFind() {
    byId('findBar').hidden = true;
    byId('findText').value = '';
    byId('matches').textContent = '';
    found = [];
    historyBox.querySelectorAll('.matched').forEach(n => n.classList.remove('matched'));
}
function moveMatch(step) {
    const query = lower(byId('findText').value.trim());
    const previous = found[position];
    previous?.classList.remove('matched');
    found = !query ? [] : [...historyBox.children].filter(row => row.message &&
        lower([row.message.content, row.message.fileName].join(' ')).includes(query));
    position = step && found.length ? (position + step + found.length) % found.length : Math.max(0, found.length-1);
    byId('matches').textContent = query ? (found.length ? (position+1)+' / '+found.length : 'Нет совпадений') : '';
    if (found.length) {
        found[position].classList.add('matched');
        found[position].scrollIntoView({block:'center'});
    }
}
byId('findText').oninput = () => moveMatch(0);
byId('findText').onkeydown = event => { if (event.key === 'Enter') moveMatch(event.shiftKey ? -1 : 1); };
window.addEventListener('fluppy-profile', () => {
    if (typeof currentUser !== 'undefined' && currentUser) loadDialogs();
});
