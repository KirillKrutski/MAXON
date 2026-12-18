(() => {
    const dialog = document.createElement('dialog');
    dialog.className = 'profile-dialog';
    dialog.setAttribute('aria-labelledby', 'profileHeading');
    dialog.innerHTML = `
        <header class="profile-bar">
            <h2 id="profileHeading"></h2>
            <button type="button" class="profile-close" aria-label="Закрыть">×</button>
        </header>
        <div class="profile-content"></div>
        <p class="profile-notice" role="status" hidden></p>`;
    document.body.append(dialog);

    const heading = dialog.querySelector('h2');
    const content = dialog.querySelector('.profile-content');
    const notice = dialog.querySelector('.profile-notice');
    const close = dialog.querySelector('.profile-close');
    close.onclick = () => dialog.close();
    dialog.addEventListener('click', event => {
        if (event.target !== dialog) return;
        const r = dialog.getBoundingClientRect();
        if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom)
            dialog.close();
    });

    function status(message = '', error = false) {
        notice.hidden = !message;
        notice.textContent = message;
        notice.classList.toggle('is-error', error);
    }

    async function request(url, data) {
        const response = await fetch(url, data ? {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify(data)
        } : {});
        const result = await response.json();
        if (!response.ok) throw new Error(result.message || 'Ошибка сервера');
        return result;
    }

    function updateHeader(profile) {
        if (!profile.self) return;
        document.documentElement.dataset.accent = profile.premium ? profile.accent : 'indigo';

        const name = document.getElementById('myDisplayName');
        if (name) {
            name.textContent = profile.displayName || profile.username;
            name.title = '@' + profile.username;
        }
        const badge = document.getElementById('myPremiumBadge');
        if (badge) {
            badge.textContent = '★';
            badge.title = 'Premium · демоверсия';
            badge.hidden = !profile.premium;
        }
        const premium = document.getElementById('premiumButton');
        if (premium) {
            premium.dataset.active = String(profile.premium);
            window.dispatchEvent(new Event('fluppy-profile'));
            premium.title = profile.premium ? 'Premium · демоверсия активна' : 'Попробовать Premium';
        }
    }

    function render(title, markup) {
        heading.textContent = title;
        content.innerHTML = markup; // Только статическая разметка. Данные профиля задаются ниже через DOM.
        status();
        dialog.scrollTop = 0;
    }

    function showProfile(profile) {
        render(profile.self ? 'Мой профиль' : 'Профиль', `
            <div class="profile-identity">
                <img class="profile-portrait" alt="">
                <div>
                    <h3></h3>
                    <p class="profile-login"></p>
                    <span class="profile-presence"></span>
                </div>
            </div>
            <p class="profile-star" hidden>★ Premium · демо</p>
            <dl class="profile-facts">
                <dt>О себе</dt><dd class="profile-bio"></dd>
                <dt>Регион</dt><dd class="profile-region"></dd>
            </dl>
            <footer class="profile-buttons" hidden>
                <button class="profile-primary" type="button">Редактировать</button>
                <button class="profile-secondary" type="button">★ Premium</button>
            </footer>`);
        const portrait = content.querySelector('img');
        portrait.src = profile.profileImageUrl;
        portrait.classList.toggle('is-premium', profile.premium);
        content.querySelector('h3').textContent = profile.displayName || profile.username;
        content.querySelector('.profile-login').textContent = '@' + profile.username;
        const presence = content.querySelector('.profile-presence');
        presence.textContent = profile.online ? 'В сети' : 'Не в сети';
        presence.classList.toggle('is-online', profile.online);
        content.querySelector('.profile-star').hidden = !profile.premium;
        content.querySelector('.profile-bio').textContent = profile.bio || 'Пока нет описания';
        content.querySelector('.profile-region').textContent = profile.region || 'Не указан';
        if (profile.self) {
            content.querySelector('footer').hidden = false;
            content.querySelector('.profile-primary').onclick = () => editProfile(profile);
            content.querySelector('.profile-secondary').onclick = () => showPremium(profile);
        }
    }

    // Не заменяем содержимое, если за время запроса пользователь открыл другое окно.
    async function save(button, path, data, onSuccess) {
        button.disabled = true;
        status('Сохраняем…');
        try {
            const profile = await request(path, data);
            updateHeader(profile);
            if (dialog.open && content.contains(button)) onSuccess(profile);
        } catch (error) {
            if (dialog.open && content.contains(button)) status(error.message, true);
        } finally {
            button.disabled = false;
        }
    }

    function editProfile(profile) {
        render('Редактировать профиль', `
            <form class="profile-editor">
                <label>Отображаемое имя<input name="displayName" maxlength="60" autocomplete="nickname"></label>
                <label>О себе<textarea name="bio" maxlength="280" rows="4" placeholder="До 280 символов"></textarea></label>
                <label>Регион<input name="region" maxlength="80" placeholder="Город или область"></label>
                <p class="profile-note">Эти поля видят другие пользователи Fluppy. Логин для входа останется прежним.</p>
                <footer class="profile-buttons">
                    <button class="profile-primary" type="submit">Сохранить</button>
                    <button class="profile-secondary" type="button">Отмена</button>
                </footer>
            </form>`);
        const form = content.querySelector('form');
        for (const key of ['displayName', 'bio', 'region']) form.elements[key].value = profile[key];
        form.elements.displayName.placeholder = profile.username;
        form.elements.displayName.focus();
        const submit = form.querySelector('[type=submit]');
        form.onsubmit = event => {
            event.preventDefault();
            if (submit.disabled) return;
            save(submit, '/api/profile/edit', Object.fromEntries(new FormData(form)), updated => {
                showProfile(updated);
                status('Профиль сохранён');
            });
        };
        form.querySelector('[type=button]').onclick = () => showProfile(profile);
    }

    function showPremium(profile) {
        render('Fluppy Premium', `
            <section class="profile-offer">
                <span>★ ДЕМО</span>
                <h3></h3>
                <p>Закрепляйте диалоги через меню чата, выбирайте цвет оформления и добавьте золотую рамку к аватару.</p>
            </section>
            <div class="palette" hidden><strong>Цвет оформления</strong><div></div></div>
            <p class="profile-note">Бесплатная демонстрация без оплаты и привязки карты. Отключить можно здесь в любой момент.</p>
            <footer class="profile-buttons">
                <button class="profile-primary" type="button"></button>
                <button class="profile-secondary" type="button">Мой профиль</button>
            </footer>`);
        content.querySelector('h3').textContent = profile.premium ? 'Premium включён' : 'Попробуйте Premium';
        if (profile.premium) {
            const palette = content.querySelector('.palette');
            palette.hidden = false;
            for (const [accent, title] of Object.entries({indigo:'Индиго',ocean:'Лазурь',mint:'Мята',plum:'Сирень',rose:'Роза'})) {
                const choice = document.createElement('button');
                choice.type = 'button';
                choice.dataset.accent = accent;
                choice.title = title;
                choice.setAttribute('aria-label', title);
                choice.setAttribute('aria-pressed',String(accent === profile.accent));
                choice.onclick = () => save(choice, '/api/profile/accent', {accent}, showPremium);
                palette.querySelector('div').append(choice);
            }
        }
        const toggle = content.querySelector('.profile-primary');
        toggle.textContent = profile.premium ? 'Отключить демо' : 'Включить демо';
        toggle.onclick = () => save(toggle, '/api/profile/premium', {enabled: !profile.premium}, showPremium);
        content.querySelector('.profile-secondary').onclick = () => showProfile(profile);
    }

    async function open(id, show) {
        render('Профиль', '<p>Загрузка…</p>');
        const loading = content.firstChild;
        if (!dialog.open) dialog.showModal();
        close.focus();
        try {
            const profile = await request('/api/profiles/' + encodeURIComponent(id));
            if (dialog.open && content.contains(loading)) {
                updateHeader(profile);
                show(profile);
            }
        } catch (error) {
            if (dialog.open && content.contains(loading)) {
                content.replaceChildren();
                status(error.message, true);
            }
        }
    }

    window.openProfile = (id = 'me') => open(id, showProfile);
    window.openPremium = () => open('me', showPremium);
    document.addEventListener('click', event => {
        const target = event.target.closest('.profile-trigger[data-user-id]');
        if (target) window.openProfile(target.dataset.userId);
    });
    request('/api/profiles/me').then(updateHeader).catch(error => console.warn('Профиль:', error.message));
})();
