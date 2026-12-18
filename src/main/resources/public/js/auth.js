(() => {
    const byId = id => document.getElementById(id);
    const feedback = byId('feedback');
    const names = {login:'Вход', register:'Регистрация', forgot:'Восстановление пароля', reset:'Новый пароль'};
    let view = 'login';
    function notice(message, error=false) {
        feedback.textContent = message;
        feedback.hidden = !message;
        feedback.classList.toggle('error', error);
    }
    function select(next) {
        const previous = byId(view+'Form');
        previous.querySelectorAll('input[type=password],input[name=code]').forEach(input=>input.value='');
        if (next==='forgot' && view==='login' && byId('forgotForm').elements.username) {
            byId('forgotForm').elements.username.value = byId('loginUsername').value.trim();
        }
        view = next;
        document.title = names[next]+' · Fluppy';
        byId('switcher').hidden = next==='forgot' || next==='reset';
        for (const tab of document.querySelectorAll('nav button')) tab.setAttribute('aria-pressed',String(tab.dataset.view===next));
        for (const form of document.forms) form.hidden = form.id!==next+'Form';
        notice('');
        const form=byId(next+'Form');
        (form.querySelector('input:not([type=hidden])') || form.querySelector('button'))?.focus();
    }
    for (const btn of document.querySelectorAll('[data-view]')) btn.onclick=()=>{ if (view!==btn.dataset.view) select(btn.dataset.view); };
    for (const form of document.forms) form.onsubmit = async event => {
        event.preventDefault();
        if (form.hidden || form.getAttribute('aria-busy')==='true') return;
        const body = new URLSearchParams(new FormData(form));
        const username = (body.get('username') || '').trim();
        if (!username) return notice('Введите имя пользователя',true);
        body.set('username',username);
        if (body.has('confirm') && body.get('password')!==body.get('confirm')) return notice('Пароли не совпадают',true);
        body.delete('confirm');
        if (body.has('password') && new TextEncoder().encode(body.get('password')).length>72) {
            return notice('Пароль слишком длинный. Максимум 72 байта.',true);
        }
        const buttons = document.querySelectorAll('button');
        const submit = form.querySelector('[type=submit]');
        if (!submit) return;
        const label=submit.textContent;
        notice('');
        form.setAttribute('aria-busy','true');
        buttons.forEach(btn=>btn.disabled=true);
        submit.textContent='Подождите…';
        try {
            const response = await fetch(form.action,{method:'POST',body,signal:AbortSignal.timeout(20000)});
            const data = await response.json();
            if (!response.ok || !data.success) return notice(data.message || 'Не удалось выполнить запрос',true);
            if (view==='login') return location.replace(data.role==='ADMIN' ? '/admin' : '/chat');
            if (view==='forgot') {
                byId('resetForm').elements.username.value=username;
                select('reset');
                return;
            }
            const registered=view==='register';
            form.reset();
            byId('loginUsername').value=username;
            select('login');
            byId('loginPassword').focus();
            notice(registered ? 'Аккаунт создан. Введите пароль для входа.' : 'Пароль изменён. Войдите с новым паролем.');
        } catch {
            notice('Нет ответа от сервера. Попробуйте ещё раз.',true);
        } finally {
            form.removeAttribute('aria-busy');
            buttons.forEach(btn=>btn.disabled=false);
            submit.textContent=label;
        }
    };
})();
