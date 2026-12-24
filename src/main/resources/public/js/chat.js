let currentUser = null;
let currentChat = null;

let messagePollingInterval = null;
let friendRequestPollingInterval = null;
let contactPollingInterval = null;

document.addEventListener('DOMContentLoaded', function() {
    initialize();
});

async function initialize() {
    await loadUser();
    setupEventListeners();
    startPolling();
}

async function loadUser() {
    try {
        const response = await fetch('/api/user/current');
        if (response.ok) {
            currentUser = await response.json();

            await fetch('/api/user/ping', { method: 'POST' });

            await updateUserStatusDisplay();
            loadFriendRequests();
            loadContacts();
            loadDialogs();
        } else {
            console.error("Пользователь не авторизован");
            window.location.href = '/';
        }
    } catch (error) {
        console.error('Ошибка загрузки пользователя:', error);
        window.location.href = '/';
    }
}

function setupEventListeners() {
    document.getElementById('sendMessageBtn')?.addEventListener('click', sendMessage);

    const messageInput = document.getElementById('messageInput');
    if (messageInput) {
        messageInput.addEventListener('keydown', function(e) {
            if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
                e.preventDefault();
                sendMessage();
            }
        });
    }

    setupPasswordChangeModal();
}

function formatFileSize(bytes) {
    if (bytes === 0) return '0 Б';
    const k = 1024;
    const sizes = ['Б', 'КБ', 'МБ', 'ГБ'];
    const i = Math.floor(Math.log(bytes) / Math.log(k));
    return parseFloat((bytes / Math.pow(k, i)).toFixed(2)) + ' ' + sizes[i];
}

async function updateUserStatusDisplay() {
    try {
        const response = await fetch('/api/user/current');
        if (response.status === 401) { location.replace('/'); return; }
        if (response.ok) {
            const updatedUser = await response.json();
            currentUser = updatedUser;

            const statusElement = document.getElementById('userStatus');
            if (statusElement) {
                if (currentUser.online || currentUser.isOnline) {
                    statusElement.textContent = 'В сети';
                    statusElement.className = 'status-online';
                } else {
                    const lastSeenText = formatLastSeen(currentUser.lastSeen);
                    statusElement.textContent = `Был(а) ${lastSeenText}`;
                    statusElement.className = 'status-offline';
                }
            }
        }
    } catch (error) {
        console.error('Ошибка обновления статуса:', error);
    }
}

function formatLastSeen(lastSeen) {
    if (!lastSeen) return 'давно';

    try {
        const lastSeenDate = new Date(lastSeen);
        const now = new Date();
        const diffMs = now - lastSeenDate;
        const diffMinutes = Math.floor(diffMs / (1000 * 60));
        const diffSeconds = Math.floor(diffMs / 1000);

        if (diffSeconds < 30) return 'только что';
        if (diffMinutes < 1) return 'менее минуты назад';
        if (diffMinutes < 60) return `${diffMinutes} мин назад`;
        if (diffMinutes < 1440) return `${Math.floor(diffMinutes / 60)} ч назад`;

        return lastSeenDate.toLocaleDateString('ru-RU', {
            day: 'numeric',
            month: 'short',
            hour: '2-digit',
            minute: '2-digit'
        });
    } catch (e) {
        return 'недавно';
    }
}

async function sendFriendRequest(toUserId) {
    if (!currentUser) {
        notifyUser('Вы не авторизованы');
        return;
    }

    try {
        const response = await fetch('/api/friend-request', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            },
            body: `toUserId=${toUserId}`
        });

        const data = await response.json();

        if (data.success) {
            notifyUser('Запрос отправлен');
            const searchResults = document.getElementById('searchResults');
            const userSearch = document.getElementById('userSearch');
            if (searchResults) searchResults.innerHTML = '';
            if (userSearch) { userSearch.value = ''; userSearch.dispatchEvent(new Event('input')); }
        } else {
            notifyUser(data.message || 'Не удалось отправить запрос');
        }
    } catch (error) {
        console.error('Ошибка отправки запроса:', error);
        notifyUser('Ошибка соединения с сервером');
    }
}

async function loadFriendRequests() {
    try {
        const response = await fetch('/api/friend-requests/incoming');
        if (!response.ok) {
            throw new Error('Ошибка загрузки запросов');
        }

        const requests = await response.json();
        displayFriendRequests(requests);
    } catch (error) {
        console.error('Ошибка загрузки запросов:', error);
    }
}

function displayFriendRequests(requests) {
    const container = document.getElementById('friendRequests');
    if (!container) return;

    setBadge('requestTotal', requests.length);
    byId('requests').hidden = activeTab !== 'contacts' || !requests.length || !!queryText();
    container.innerHTML = requests.map(request => `
        <div class="friend-request-item">
            <div class="request-info">
                <strong>${escapeName(request.fromUsername)}</strong>
                <span>хочет добавить вас в друзья</span>
            </div>
            <div class="request-actions">
                <button class="btn-small accept-btn"
                        onclick="acceptFriendRequest(${request.id})"
                        title="Принять запрос">
                    Принять
                </button>
                <button class="btn-small reject-btn"
                        onclick="rejectFriendRequest(${request.id})"
                        title="Отклонить запрос">
                    Отклонить
                </button>
            </div>
        </div>
    `).join('');
}

async function acceptFriendRequest(requestId) {
    try {
        const response = await fetch(`/api/friend-requests/${requestId}/accept`, {
            method: 'POST'
        });

        const data = await response.json();

        if (data.success) {
            notifyUser('Пользователь добавлен в друзья');
            loadFriendRequests();
            loadContacts();
        } else {
            notifyUser('Ошибка принятия запроса: ' + data.message);
        }
    } catch (error) {
        console.error('Ошибка принятия запроса:', error);
        notifyUser('Ошибка соединения с сервером');
    }
}

async function rejectFriendRequest(requestId) {
    if (!await askUser('Отклонить заявку?', 'Отклонить')) {
        return;
    }

    try {
        const response = await fetch(`/api/friend-requests/${requestId}/reject`, {
            method: 'POST'
        });

        const data = await response.json();

        if (data.success) {
            notifyUser('Запрос отклонен');
            loadFriendRequests();
        } else {
            notifyUser('Ошибка отклонения запроса');
        }
    } catch (error) {
        console.error('Ошибка отклонения запроса:', error);
        notifyUser('Ошибка соединения с сервером');
    }
}

async function loadContacts() {
    try {
        const response = await fetch('/api/contacts');
        if (!response.ok) {
            throw new Error('Не удалось загрузить друзей');
        }

        contacts = await response.json();
        renderLists();
        updateChatHeader();
    } catch (error) {
        console.error('Не удалось загрузить друзей:', error);
    }
}

async function startChat(userId, username) {
    try {
        const response = await fetch('/api/chats/private', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            },
            body: `otherUserId=${userId}`
        });

        const data = await response.json();

        if (data.success && data.chatId) {
            const person = contacts.find(c=>c.id === userId);
            openChat(dialogs.find(d=>d.id===data.chatId) || {
                ...person, id: data.chatId, userId, name: username, isPrivate: true,
                online: person?.online || person?.isOnline
            });
        } else {
            notifyUser('Ошибка создания чата: ' + (data.message || 'Неизвестная ошибка'));
        }
    } catch (error) {
        console.error('Ошибка начала чата:', error);
        notifyUser('Ошибка соединения с сервером');
    }
}

function openChat(chat) {
    if (currentChat?.id !== chat.id) {
        keepDraft();
        resetConversation();
        hideFind();
        composer.value = drafts.get(chat.id) || '';
        drafts.delete(chat.id);
    }
    currentChat = chat;
    document.querySelector('.chat-container').classList.add('in-chat');
    byId('privateTools').open = false;
    document.querySelector('.no-chat-selected').classList.add('hidden');
    byId('activeChat').classList.remove('hidden');
    showContactsTab('dialogs');
    updateChatHeader();
    resizeInput();
    if (!sending) {
        composer.disabled = false;
        sendButton.disabled = false;
        if (matchMedia('(pointer: fine)').matches) composer.focus();
    }
    loadChatMessages(chat.id);
    startMessagePolling(chat.id);
}

function startMessagePolling(chatId) {
    if (messagePollingInterval) {
        clearInterval(messagePollingInterval);
    }

    messagePollingInterval = setInterval(async () => {
        if (currentChat && currentChat.id === chatId) {
            await loadChatMessages(chatId);
        }
    }, 2000);
}

function stopMessagePolling() {
    if (messagePollingInterval) {
        clearInterval(messagePollingInterval);
        messagePollingInterval = null;
    }
}

async function deleteMessage(messageId) {
    if (!await askUser('Удалить сообщение у всех?', 'Удалить')) return;

    try {
        const response = await fetch(`/api/messages/${messageId}`, {
            method: 'DELETE'
        });

        const data = await response.json();
        if (data.success && currentChat) {
            await loadChatMessages(currentChat.id);
            loadDialogs();
        } else if (!data.success) {
            notifyUser('Не удалось удалить сообщение.');
        }
    } catch (error) {
        console.error('Ошибка удаления сообщения:', error);
        notifyUser('Ошибка удаления сообщения');
    }
}

async function reportMessage(messageId) {
    const reason = await askUser('Причина жалобы', 'Отправить', true);
    if (!reason) return;

    try {
        const response = await fetch('/api/reports', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            },
            body: `messageId=${messageId}&reason=${encodeURIComponent(reason)}`
        });

        const data = await response.json();
        if (data.success) {
            notifyUser('Жалоба отправлена администратору');
        } else {
            notifyUser(data.message || 'Ошибка отправки жалобы');
        }
    } catch (error) {
        console.error('Ошибка отправки жалобы:', error);
        notifyUser('Ошибка отправки жалобы');
    }
}

function setupPasswordChangeModal() {
    const passwordInputs = document.querySelectorAll('#changePasswordModal input[type="password"]');
    passwordInputs.forEach(input => {
        input.addEventListener('keypress', function(e) {
            if (e.key === 'Enter') {
                changePassword();
            }
        });
    });
}

function showChangePasswordModal() {
    const modal = document.getElementById('changePasswordModal');
    if (modal) {
        modal.classList.remove('hidden');
        document.getElementById('currentPassword').value = '';
        document.getElementById('newPassword').value = '';
        document.getElementById('confirmNewPassword').value = '';
        document.getElementById('changePasswordMessage').textContent = '';
    }
}

function hideChangePasswordModal() {
    const modal = document.getElementById('changePasswordModal');
    if (modal) modal.classList.add('hidden');
}

async function changePassword() {
    const currentPassword = document.getElementById('currentPassword')?.value;
    const newPassword = document.getElementById('newPassword')?.value;
    const confirmNewPassword = document.getElementById('confirmNewPassword')?.value;
    const messageElement = document.getElementById('changePasswordMessage');
    const changeBtn = document.querySelector('#changePasswordModal .btn-primary');

    if (!currentPassword || !newPassword || !confirmNewPassword) {
        showChangePasswordMessage('Заполните все поля', 'error');
        return;
    }

    if (newPassword.length < 3) {
        showChangePasswordMessage('Новый пароль должен содержать минимум 3 символа', 'error');
        return;
    }

    if (newPassword !== confirmNewPassword) {
        showChangePasswordMessage('Новые пароли не совпадают', 'error');
        return;
    }

    if (changeBtn) {
        changeBtn.textContent = 'Смена...';
        changeBtn.disabled = true;
    }

    try {
        const response = await fetch('/api/change-password', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            },
            body: `currentPassword=${encodeURIComponent(currentPassword)}&newPassword=${encodeURIComponent(newPassword)}`
        });

        const data = await response.json();

        if (data.success) {
            showChangePasswordMessage('Пароль успешно изменен!', 'success');
            setTimeout(() => {
                hideChangePasswordModal();
            }, 2000);
        } else {
            showChangePasswordMessage(data.message || 'Ошибка смены пароля', 'error');
        }
    } catch (error) {
        console.error('Ошибка смены пароля:', error);
        showChangePasswordMessage('Ошибка соединения с сервером', 'error');
    } finally {
        if (changeBtn) {
            changeBtn.textContent = 'Сменить пароль';
            changeBtn.disabled = false;
        }
    }
}

function showChangePasswordMessage(message, type) {
    const element = document.getElementById('changePasswordMessage');
    if (element) {
        element.textContent = message;
        element.className = `message ${type}`;
    }
}

function startPolling() {
    dialogTimer = setInterval(() => { if (!document.hidden) loadDialogs(); }, 3000);
    friendRequestPollingInterval = setInterval(() => {
        if (currentUser) {
            loadFriendRequests();
        }
    }, 10000);

    contactPollingInterval = setInterval(() => {
        if (currentUser) {
            loadContacts();
            updateUserStatusDisplay();
        }
    }, 15000);

    setInterval(() => {
        if (currentUser) {
            fetch('/api/user/ping', { method: 'POST' });
        }
    }, 30000);
}

function stopPolling() {
    clearInterval(dialogTimer);
    if (friendRequestPollingInterval) {
        clearInterval(friendRequestPollingInterval);
    }
    if (contactPollingInterval) {
        clearInterval(contactPollingInterval);
    }
    stopMessagePolling();
}

async function logout() {
    if (!await askUser('Выйти из Fluppy?', 'Выйти')) {
        return;
    }

    stopPolling();

    try {
        await fetch('/api/logout', {
            method: 'POST',
            headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
            }
        });

        window.location.href = '/';
    } catch (error) {
        console.error('Ошибка выхода:', error);
        window.location.href = '/';
    }
}

// Потеря фокуса не завершает сеанс. При возврате обновляем статус сразу.
window.addEventListener('pageshow', async event => {
    if (!event.persisted) return;
    await fetch('/api/user/ping', { method: 'POST' });
    updateUserStatusDisplay();
});
window.addEventListener('pagehide', () => navigator.sendBeacon('/api/user/logout'));

const avatarInput = document.getElementById('avatarUpload');
const avatarButton = document.getElementById('chooseAvatar');
avatarButton.addEventListener('click', () => avatarInput.click());
avatarInput.addEventListener('change', async () => {
    const file = avatarInput.files[0];
    if (!file) return;
    avatarInput.value = '';
    if (file.size > 5 * 1024 * 1024) {
        notifyUser('Выберите изображение размером до 5 МБ.');
        return;
    }
    avatarButton.disabled = true;
    try {
        await uploadAvatar(file);
    } finally {
        avatarButton.disabled = false;
    }
});

async function uploadAvatar(file) {
    const formData = new FormData();
    formData.append('avatar', file);

    try {
        const response = await fetch('/api/profile/upload-avatar', {
            method: 'POST',
            body: formData
        });

        const data = await response.json();
        if (data.success) {
            notifyUser('Аватар обновлён');
            location.reload();
        } else {
            notifyUser('Ошибка: ' + data.message);
        }
    } catch (error) {
        console.error('Ошибка загрузки аватарки:', error);
        notifyUser('Ошибка загрузки файла');
    }
}

window.sendFriendRequest = sendFriendRequest;
window.acceptFriendRequest = acceptFriendRequest;
window.rejectFriendRequest = rejectFriendRequest;
window.startChat = startChat;
window.deleteMessage = deleteMessage;
window.reportMessage = reportMessage;
window.sendMessage = sendMessage;
window.logout = logout;
window.showChangePasswordModal = showChangePasswordModal;
window.hideChangePasswordModal = hideChangePasswordModal;
window.changePassword = changePassword;

window.formatFileSize = formatFileSize;
window.formatLastSeen = formatLastSeen;
