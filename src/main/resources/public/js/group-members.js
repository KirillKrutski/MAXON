const groupMembersDialog = byId('groupMembers');
const groupMembersStatus = byId('groupMembersStatus');
const groupFriendSearch = byId('groupFriendSearch');
let groupMembersState;

function setGroupMembersStatus(text, error = false) {
    groupMembersStatus.textContent = text;
    groupMembersStatus.classList.toggle('is-error', error);
}

function showGroupMembersView(state, inviting) {
    state.inviting = inviting;
    byId('groupMembersTab').setAttribute('aria-pressed', String(!inviting));
    byId('groupInviteOpen').setAttribute('aria-pressed', String(inviting));
    byId('groupMembersView').hidden = inviting;
    byId('groupInviteView').hidden = !inviting;
    setGroupMembersStatus('');
}

async function openGroupMembers(chatId) {
    if (groupMembersDialog.open) return;
    const state = {chatId, members: [], friends: [], canManage: false, inviting: false, busy: false};
    groupMembersState = state;
    showGroupMembersView(state, false);
    renderGroupMembers(state);
    setGroupMembersStatus('Загрузка участников…');
    groupMembersDialog.showModal();
    await loadGroupMembers(state);
}

function isGroupMembersOpen(state) {
    return groupMembersDialog.open && groupMembersState === state;
}

async function loadGroupMembers(state) {
    try {
        const response = await fetch('/api/chats/' + state.chatId + '/members', {cache: 'no-store'});
        if (response.status === 401) return location.replace('/');
        if (!response.ok) throw new Error('Не удалось загрузить участников');
        const {members, canManage} = await response.json();
        if (!isGroupMembersOpen(state)) return;
        state.members = members;
        state.canManage = canManage;
        renderGroupMembers(state);
        setGroupMembersStatus('');
    } catch (error) {
        if (isGroupMembersOpen(state)) setGroupMembersStatus(error.message, true);
    }
}

function groupPersonRow(person, description) {
    const row = el('li', 'group-person');
    const portrait = avatar(person);
    portrait.setAttribute('aria-hidden', 'true');
    const label = el('div', 'group-person-label');
    label.append(el('strong', '', person.name));
    if (description) label.append(el('small', '', description));
    row.append(portrait, label);
    return row;
}

function renderGroupMembers(state) {
    const list = byId('groupMembersList');
    list.replaceChildren();
    byId('groupInviteOpen').disabled = !state.members.length;
    byId('groupMembersTab').textContent = state.members.length ? 'Участники · ' + state.members.length : 'Участники';
    for (const member of state.members) {
        const self = member.id === currentUser.id;
        const row = groupPersonRow(member, member.owner ? 'Создатель группы' : self ? 'Вы' : '');
        if (!member.owner && (state.canManage || self)) {
            const button = action('group-person-action danger', self ? 'Выйти' : 'Удалить', async () => {
                if (state.busy) return;
                const question = self ? 'Выйти из группы?' : 'Удалить ' + member.name + ' из группы?';
                if (!await askUser(question, button.textContent)) return;
                await updateGroupMembers(state, member, false);
            });
            button.setAttribute('aria-label', self ? 'Выйти из группы' : 'Удалить ' + member.name + ' из группы');
            row.append(button);
        }
        list.append(row);
    }
}

async function openGroupFriends() {
    const state = groupMembersState;
    if (!state || state.inviting || state.busy) return;
    showGroupMembersView(state, true);
    groupFriendSearch.value = '';
    byId('groupFriendSearchField').hidden = true;
    byId('groupFriendsList').replaceChildren();
    byId('groupFriendsEmpty').hidden = true;
    const owner = state.members.find(member => member.owner);
    byId('groupInviteNote').textContent = state.canManage
        ? 'Новые участники увидят всю историю переписки.'
        : 'Добавлять друзей может только создатель группы' +
          (owner ? ' — ' + owner.name : '') + '.';
    setGroupMembersStatus('Загрузка друзей…');
    try {
        const response = await fetch('/api/contacts', {cache: 'no-store'});
        if (response.status === 401) return location.replace('/');
        if (!response.ok) throw new Error('Не удалось загрузить друзей');
        const friends = await response.json();
        if (!isGroupMembersOpen(state) || !state.inviting) return;
        const memberIds = new Set(state.members.map(member => member.id));
        state.friends = friends.filter(friend => !memberIds.has(friend.id));
        renderGroupFriends(state);
        setGroupMembersStatus('');
    } catch (error) {
        if (isGroupMembersOpen(state) && state.inviting) setGroupMembersStatus(error.message, true);
    }
}

function renderGroupFriends(state) {
    const list = byId('groupFriendsList');
    const empty = byId('groupFriendsEmpty');
    const query = lower(groupFriendSearch.value.trim());
    list.replaceChildren();
    byId('groupFriendSearchField').hidden = state.friends.length === 0;
    for (const friend of state.friends) {
        const name = friend.displayName || friend.username;
        if (![name, friend.username].some(value => lower(value).includes(query))) continue;
        const row = groupPersonRow({...friend, name}, name === friend.username ? '' : friend.username);
        if (!state.canManage) {
            list.append(row);
            continue;
        }
        const button = action('group-person-action group-person-add', 'Добавить', () =>
            updateGroupMembers(state, {...friend, name}, true));
        button.setAttribute('aria-label', 'Добавить ' + name + ' в группу');
        row.append(button);
        list.append(row);
    }
    empty.hidden = list.children.length > 0;
    if (!empty.hidden) empty.textContent = state.friends.length ? 'Никого не нашли' : 'Нет друзей, которых можно добавить';
}

async function updateGroupMembers(state, person, adding) {
    if (state.busy || !isGroupMembersOpen(state) || (adding && !state.canManage)) return;
    state.busy = true;
    const url = '/api/chats/' + state.chatId + '/members';
    setGroupMembersStatus('');
    try {
        await change(adding ? url : url + '/' + person.id, adding
            ? {method: 'POST', body: new URLSearchParams({userId: person.id})}
            : {method: 'DELETE'});
        if (!adding && person.id === currentUser.id) {
            if (isGroupMembersOpen(state)) groupMembersDialog.close();
            if (currentChat?.id === state.chatId) closeChat();
        } else if (isGroupMembersOpen(state)) {
            if (adding) {
                state.members.push({id: person.id, name: person.name, owner: false, profileImageUrl: person.profileImageUrl});
                state.friends = state.friends.filter(friend => friend.id !== person.id);
                if (state.inviting) {
                    renderGroupFriends(state);
                    setGroupMembersStatus(person.name + ' теперь в группе');
                }
            } else {
                state.members = state.members.filter(member => member.id !== person.id);
            }
            renderGroupMembers(state);
        }
        loadDialogs();
    } catch (error) {
        if (isGroupMembersOpen(state)) setGroupMembersStatus(error.message, true);
    } finally {
        state.busy = false;
    }
}

byId('groupInviteOpen').addEventListener('click', openGroupFriends);
byId('groupMembersTab').addEventListener('click', () => {
    if (groupMembersState.inviting) showGroupMembersView(groupMembersState, false);
});
groupFriendSearch.addEventListener('input', () => renderGroupFriends(groupMembersState));
