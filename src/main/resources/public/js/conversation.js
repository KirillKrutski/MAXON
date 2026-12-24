// Обновляем сообщения по id, чтобы опрос не прерывал воспроизведение и ввод.
const byId = id => document.getElementById(id);
const historyBox = byId('messagesContainer');
const composer = byId('messageInput');
const sendButton = byId('sendMessageBtn');
const replyBar = byId('replyBar');
let replyId = null;
let sending = false;
let historyVersion = 0;
let chatGeneration = 0;
let errorTimer;

function el(tag, cls, text) {
    const node = document.createElement(tag);
    node.className = cls;
    if (text != null) node.textContent = text;
    return node;
}

function action(cls, text, callback) {
    const btn = el('button', cls, text);
    btn.type = 'button';
    btn.onclick = callback;
    return btn;
}

function escapeName(name) {
    return el('span', '', name).innerHTML;
}

function chatError(message) {
    clearTimeout(errorTimer);
    const box = byId('chatError');
    box.textContent = message;
    box.hidden = !message;
    if (message) errorTimer = setTimeout(() => { box.hidden = true; }, 5500);
}

function resetConversation() {
    hidePickers();
    chatGeneration++;
    historyVersion++;
    sending = false;
    composer.disabled = false;
    composer.readOnly = false;
    composer.value = '';
    sendButton.removeAttribute('aria-busy');
    sendButton.disabled = false;
    chatMedia.clear();
    chatMedia.setDisabled(false);
    cancelReply();
    chatError('');
    historyBox.replaceChildren();
}

function closeChat() {
    keepDraft();
    hideFind();
    stopMessagePolling();
    resetConversation();
    currentChat = null;
    renderLists();
    byId('activeChat').classList.add('hidden');
    document.querySelector('.no-chat-selected').classList.remove('hidden');
    document.querySelector('.chat-container').classList.remove('in-chat');
}

async function change(url, options) {
    const response = await fetch(url, options);
    if (response.status === 401) {
        location.replace('/');
        throw new Error('Войдите в аккаунт');
    }
    const result = await response.json().catch(() => ({}));
    if (!response.ok || !result.success) {
        throw new Error(result.message || (response.status === 413 ? 'Файл превышает 10 МБ' : 'Не удалось сохранить изменения'));
    }
    return result;
}

async function removePrivate(friend) {
    const chat = currentChat;
    if (!chat?.isPrivate) return;
    byId('privateTools').open = false;
    const question = friend
        ? 'Удалить ' + chat.name + ' из друзей? Вы исчезнете из списков друзей друг друга. История сохранится.'
        : 'Удалить историю этого чата только у вас? Собеседник сохранит переписку. Отменить действие нельзя.';
    if (!await askUser(question, 'Удалить')) return;
    try {
        await change(friend ? '/api/contacts/' + chat.userId : '/api/chats/' + chat.id + '/history', {method:'DELETE'});
        if (currentChat?.id === chat.id) closeChat();
        if (!friend) drafts.delete(chat.id);
        await Promise.all([loadContacts(),loadDialogs()]);
    } catch (e) { chatError(e.message); }
}

function excerpt(message) {
    if (!message) return 'Сообщение недоступно';
    return (message.content || (message.fileType === 'voice' ? 'Голосовое сообщение' : message.fileName) || 'Вложение').slice(0, 130);
}

function cancelReply() {
    replyId = null;
    replyBar.hidden = true;
}

function replyTo(message) {
    if (sending) return;
    replyId = message.id;
    replyBar.querySelector('strong').textContent = 'Ответ для ' + message.senderName;
    replyBar.querySelector('p').textContent = excerpt(message);
    replyBar.hidden = false;
    composer.focus();
}

function jumpTo(id) {
    const item = byId('msg-' + id);
    if (!item) return;
    item.scrollIntoView({block:'center', behavior:'smooth'});
    item.classList.add('highlighted');
    setTimeout(() => item.classList.remove('highlighted'), 1600);
}

function fileBlock(m) {
    const block = el('div', 'attachment');
    const src = m.fileUrl;
    if (m.fileType === 'sticker' && /^\/stickers\/[a-z0-9_-]+\/[0-9]+\.png$/.test(src)) {
        const image = el('img', 'chat-sticker');
        image.alt = 'Стикер';
        image.loading = 'lazy';
        image.src = src;
        block.append(image);
        return block;
    }
    if (!src?.startsWith('/api/files/chat_files/')) return block;
    if (m.fileType === 'image') {
        const view = el('a', 'image-view');
        view.href = src;
        view.target = '_blank';
        view.rel = 'noopener';
        const img = el('img', 'chat-picture');
        img.alt = m.fileName;
        img.src = src;
        view.append(img);
        block.append(view);
    } else if (['voice', 'audio', 'video'].includes(m.fileType)) {
        const player = el(m.fileType === 'video' ? 'video' : 'audio', 'chat-player');
        player.controls = true;
        player.preload = 'metadata';
        player.src = src;
        player.addEventListener('play', () => {
            historyBox.querySelectorAll('.chat-player').forEach(other => { if (other !== player) other.pause(); });
        });
        block.append(player);
    }
    const link = el('a', 'file-link');
    link.href = src;
    link.download = m.fileName;
    link.append(el('span', '', m.fileType === 'voice' ? 'Голосовое сообщение' : m.fileName),
                el('small', '', '↓ ' + formatFileSize(m.fileSize)));
    block.append(link);
    return block;
}

async function mutateMessage(id, reaction, data) {
    const chatId = currentChat.id;
    try {
        await change('/api/messages/' + id + (reaction ? '/reaction' : ''), {
            method: reaction ? 'POST' : 'PATCH',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify(data)
        });
        if (currentChat?.id === chatId) await loadChatMessages(chatId);
        if (!reaction) loadDialogs();
        return true;
    } catch (e) { chatError(e.message); return false; }
}

function editMessage(row, m) {
    if (row.querySelector('form')) return;
    const form = el('form', 'inline-edit');
    const input = el('textarea', '');
    input.value = m.content || '';
    input.setAttribute('aria-label', 'Изменить сообщение');
    const save = el('button', 'btn-small', 'Сохранить');
    const text = row.querySelector('.message-content');
    const actions = row.querySelector('.message-options');
    const done = () => { form.remove(); text.hidden = !text.textContent; actions.hidden = false; };
    form.append(input, save, action('message-action', 'Отмена', done));
    text.hidden = actions.hidden = true;
    text.after(form);
    input.focus();
    input.onkeydown = e => { if (e.key === 'Escape') done(); };
    form.onsubmit = async e => {
        e.preventDefault();
        if (!input.value.trim() && !m.hasFile) return chatError('Введите текст сообщения');
        save.disabled = true;
        if (await mutateMessage(m.id, false, {content:input.value.trim()})) done();
        save.disabled = false;
    };
}

function hidePickers() {
    document.querySelector('.message-menu')?.remove();
}
document.addEventListener('click', e => {
    if (!e.target.closest('.message-options,.message-menu')) hidePickers();
});
document.addEventListener('keydown', e => {
    if (e.key === 'Escape') {
        hidePickers();
        if (e.target === composer) cancelReply();
    }
});
historyBox.addEventListener('scroll', hidePickers);
window.addEventListener('resize', hidePickers);

function messageMenu(row) {
    const m = row.message;
    const wasOpen = document.querySelector('.message-menu')?.dataset.id === String(m.id);
    hidePickers();
    if (wasOpen || row.querySelector('form')) return;
    const menu = el('div','message-menu menu');
    menu.dataset.id = m.id;
    const picker = el('div', 'emoji-picker');
    for (const emoji of ['👍','❤️','😂','🔥','😮','😢']) {
        const button = action('', emoji, () => mutateMessage(m.id, true, {emoji}));
        button.setAttribute('aria-pressed',String(m.reactions?.some(r => r.mine && r.emoji===emoji) || false));
        picker.append(button);
    }
    menu.append(picker, action('reply-btn','Ответить', () => replyTo(m)));
    if (m.content) menu.append(action('', 'Скопировать',async () => {
        try { await navigator.clipboard.writeText(m.content); notifyUser('Текст скопирован'); }
        catch { notifyUser('Браузер не разрешил копирование'); }
    }));
    if (m.senderId === currentUser.id) {
        menu.append(action('edit-btn','Изменить', () => editMessage(row,m)),
            action('danger delete-message','Удалить', () => deleteMessage(m.id)));
    } else menu.append(action('report-message','Пожаловаться', () => reportMessage(m.id)));
    menu.addEventListener('click',hidePickers);
    document.body.append(menu);
    const anchor = row.querySelector('.message-options').getBoundingClientRect();
    menu.style.left = Math.max(8, Math.min(innerWidth-menu.offsetWidth-8,anchor.right-menu.offsetWidth))+'px';
    menu.style.top = Math.max(8, anchor.bottom+menu.offsetHeight+6 < innerHeight ?
        anchor.bottom+4 : anchor.top-menu.offsetHeight-4)+'px';
}

function makeRow(m) {
    const own = m.senderId === currentUser.id;
    const row = el('article', 'message-item ' + (own ? 'own' : 'other'));
    if (m.fileType === 'sticker') row.classList.add('sticker-message');
    row.id = 'msg-' + m.id;
    if (!own && currentChat.isGroup) {
        const sender = el('button', 'message-sender profile-trigger', m.senderName);
        sender.dataset.userId = m.senderId;
        row.append(sender);
    }
    if (m.replyToId) row.append(action('reply-quote', '', () => jumpTo(m.replyToId)));
    row.append(el('div', 'message-content'));
    if (m.hasFile) row.append(fileBlock(m));
    const options = action('message-options', '', () => messageMenu(row));
    options.title = 'Действия и реакции';
    options.setAttribute('aria-label',options.title);
    options.append(icon('more'));
    const meta = el('div', 'message-meta');
    meta.append(el('div', 'reactions'), el('span','message-time'), options);
    row.append(meta);
    row.oncontextmenu = event => {
        if (event.target.closest('audio,video,img,a,textarea') || getSelection().toString()) return;
        event.preventDefault();
        messageMenu(row);
    };
    return row;
}

function updateRow(row, m, parent) {
    const signature = JSON.stringify([m.content, m.editedAt, m.reactions, parent?.id, parent?.content]);
    if (row.signature === signature) return;
    row.signature = signature;
    row.message = m;
    const text = row.querySelector('.message-content');
    text.textContent = m.content || '';
    text.hidden = !m.content || !!row.querySelector('form');
    row.querySelector('.message-time').textContent = (m.editedAt ? 'изменено · ' : '') +
        new Date(m.createdAt).toLocaleTimeString('ru-RU', {hour:'2-digit', minute:'2-digit'});
    if (m.replyToId) {
        const quote = row.querySelector('.reply-quote');
        quote.disabled = !parent;
        quote.replaceChildren(el('strong','',parent?.senderName || 'Ответ'), el('span','',excerpt(parent)));
    }
    const reactions = row.querySelector('.reactions');
    reactions.replaceChildren();
    for (const r of m.reactions || []) {
        const count = action('reaction-count', r.emoji + ' ' + r.count, () => mutateMessage(m.id, true, {emoji:r.emoji}));
        count.setAttribute('aria-pressed', String(r.mine));
        count.title = r.mine ? 'Снять реакцию' : 'Поставить реакцию';
        reactions.append(count);
    }
}

function displayMessages(messages, forceBottom) {
    const stick = forceBottom || !historyBox.querySelector('article') ||
        historyBox.scrollHeight - historyBox.clientHeight - historyBox.scrollTop < 80;
    const byMessage = new Map(messages.map(m => [m.id, m]));
    for (const row of Array.from(historyBox.children)) {
        if (!byMessage.has(row.message?.id)) {
            if (row.querySelector('audio,video')) row.querySelector('audio,video').pause();
            if (document.querySelector('.message-menu')?.dataset.id === String(row.message?.id)) hidePickers();
            row.remove();
        }
    }
    if (replyId && !byMessage.has(replyId)) cancelReply();
    if (!messages.length) {
        historyBox.append(el('div', 'no-messages', 'Начните переписку'));
        onScrollHistory();
        return;
    }
    let previous = null;
    let lastDay;
    for (const message of messages) {
        const row = byId('msg-' + message.id) || makeRow(message);
        updateRow(row, message, byMessage.get(message.replyToId));
        const day = dayLabel(message.createdAt);
        if (day !== lastDay) row.dataset.day = day;
        else delete row.dataset.day;
        lastDay = day;
        const next = previous ? previous.nextElementSibling : historyBox.firstElementChild;
        if (next !== row) historyBox.insertBefore(row, next);
        previous = row;
    }
    if (stick) historyBox.scrollTop = historyBox.scrollHeight;
    onScrollHistory();
}

async function loadChatMessages(chatId, forceBottom = false) {
    const version = ++historyVersion;
    try {
        const response = await fetch('/api/chats/' + chatId + '/messages', {cache:'no-store'});
        if (response.status === 401) return location.replace('/');
        if (response.status === 403 && version === historyVersion && currentChat?.id === chatId && currentChat.isGroup) {
            closeChat();
            loadDialogs();
            return;
        }
        if (!response.ok) throw new Error();
        const messages = await response.json();
        if (version === historyVersion && currentChat?.id === chatId) displayMessages(messages, forceBottom);
    } catch {
        if (version === historyVersion) chatError('Не удалось обновить переписку');
    }
}

function sendMessage() {
    return submitMessage();
}

function sendSticker(src) {
    return submitMessage(src);
}

async function submitMessage(stickerSrc) {
    if (!currentChat || !currentUser || sending || chatMedia.isBusy()) return;
    const file = chatMedia.getFile();
    const text = stickerSrc ? '' : composer.value.trim();
    if (stickerSrc ? file : !file && !text) return;
    const chatId = currentChat.id;
    const generation = chatGeneration;
    const body = new FormData();
    body.append('chatId', chatId);
    body.append('content', text);
    if (replyId) body.append('replyToId', replyId);
    if (stickerSrc) body.append('sticker', stickerSrc);
    if (file) body.append('file', file, file.name);
    if (chatMedia.isVoice()) body.append('voice', 'true');
    sending = true;
    chatMedia.setDisabled(true);
    sendButton.disabled = true;
    composer.readOnly = true;
    sendButton.setAttribute('aria-busy','true');
    try {
        await change('/api/messages/upload-file', {method:'POST', body});
        if (generation !== chatGeneration) return;
        if (!stickerSrc) composer.value = '';
        chatMedia.clear();
        cancelReply();
        chatError('');
        resizeInput();
        loadDialogs();
        await loadChatMessages(chatId, true);
    } catch (e) {
        if (generation === chatGeneration) chatError(e.message);
    } finally {
        if (generation === chatGeneration) {
            sending = false;
            chatMedia.setDisabled(false);
            composer.readOnly = false;
            sendButton.disabled = false;
            sendButton.removeAttribute('aria-busy');
            if (!stickerSrc || matchMedia('(pointer: fine)').matches) composer.focus();
        }
    }
}
