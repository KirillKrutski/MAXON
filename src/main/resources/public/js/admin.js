(() => {
    'use strict';
    const $ = id => document.getElementById(id);
    const paths = {
        people: 'M15 21v-2a5 5 0 0 0-5-5H7a5 5 0 0 0-5 5v2M12.5 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM16 4a4 4 0 0 1 0 7m2 4q4 1 4 6',
        clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 7v5l3 2',
        shield:'M12 2 3.5 5v6c0 6 5 9 8.5 11 3.5-2 8.5-5 8.5-11V5L12 2ZM8 12l3 3 5-6',
        flag:'M5 22V4c6-5 8 4 15 0v11c-7 4-9-5-15 0',
        chat:'M21 12a9 9 0 0 1-12 8.5L3 22l1.5-6A9 9 0 1 1 21 12ZM8 11h8m-8 4h4',
        pulse:'M2 12h5l3-9 4 18 3-9h5', ban:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0ZM5 5l14 14',
        exit:'M10 3H4v18h6M9 12h13m-5-5 5 5-5 5', close:'M6 6l12 12M6 18 18 6',
        search:'M18 10.5a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0ZM16 16l5 5',
        refresh:'M4 10a8 8 0 0 1 14-4l2 3m0-5v5h-5m5 5a8 8 0 0 1-14 4l-2-3m0 5v-5h5',
        left:'M15 6l-6 6 6 6', right:'M9 6l6 6-6 6'
    };
    function icon(key) {
        const svg = document.createElementNS('http://www.w3.org/2000/svg','svg');
        svg.setAttribute('class','ico');
        svg.setAttribute('viewBox','0 0 24 24');
        svg.setAttribute('aria-hidden','true');
        const path = document.createElementNS(svg.namespaceURI,'path');
        path.setAttribute('d',paths[key]);
        svg.append(path);
        return svg;
    }
    document.querySelectorAll('[data-icon]').forEach(n => n.prepend(icon(n.dataset.icon)));
    function el(tag, cls, text) {
        const node = document.createElement(tag);
        node.className = cls;
        if (text != null) node.textContent = text;
        return node;
    }
    function button(text, cls, click) {
        const node = el('button',cls,text);
        node.type = 'button';
        node.onclick = click;
        return node;
    }
    const titles = {users:'Пользователи', reports:'Жалобы', log:'Журнал действий'};
    const hints = {users:'Имя, логин или ID',reports:'Имя, причина или текст',log:'Имя, действие или причина'};
    const filters = {
        users:{all:'Все',online:'В сети',blocked:'Заблокированы'},
        reports:{all:'На рассмотрении'},
        log:{all:'Все',blocks:'Блокировки',reviews:'Жалобы'}
    };
    const stamp = time => time ? new Date(time).toLocaleString('ru-RU',
        {day:'2-digit',month:'short',year:'numeric',hour:'2-digit',minute:'2-digit'}) : '—';
    let data, section = 'users', filter = 'all', page = 0, version = 0, toastTimer;
    const perPage = 12;
    const dialog = $('modal');
    const search = $('search');
    const rows = $('rows');

    function navigate(to, scope='all') {
        section = to;
        filter = scope;
        page = 0;
        $('pageTitle').textContent = titles[to];
        search.value = '';
        search.placeholder = hints[to];
        document.querySelectorAll('[data-section]').forEach(n => {
            if (n.dataset.section === to) n.setAttribute('aria-current','page');
            else n.removeAttribute('aria-current');
        });
        $('filters').replaceChildren();
        for (const [key,label] of Object.entries(filters[to])) {
            const item = button(label,'',() => {
                filter = key;
                page = 0;
                render();
            });
            item.dataset.filter = key;
            $('filters').append(item);
        }
        render();
    }

    function account(user) {
        const row = el('div','row');
        const person = el('div','person');
        const name = user.displayName || user.username;
        const avatar = el('span','avatar t' + user.id%5,Array.from(name)[0]?.toUpperCase());
        if (user.avatar?.startsWith('/api/files/')) {
            const img = el('img','');
            img.alt = '';
            img.onerror = () => img.remove();
            img.src = user.avatar;
            avatar.append(img);
        }
        const text = el('div','');
        const title = el('strong','',name);
        if (user.premium) {
            const star = el('span','star','★');
            star.title = 'Premium';
            title.append(star);
        }
        text.append(title,el('small','',(user.displayName ? '@' + user.username + ' · ' : '') + 'ID ' + user.id));
        person.append(avatar,text);
        const status = el('div','');
        status.append(user.blocked ? el('span','tag red','Блокировка') :
            user.online ? el('span','tag green','В сети') : el('span','tag gray','Не в сети'));
        if (user.blocked) status.append(el('small','',user.until ? 'До ' + stamp(user.until) : 'Бессрочно'));
        const activity = el('div','time',user.online ? 'Сейчас' : stamp(user.lastSeen));
        if (user.blocked && user.reason) activity.append(el('small','','Причина — ' + user.reason));
        const action = user.blocked ? button('Разблокировать','action positive',()=>ask('unblock',user)) :
            button('Заблокировать','action block',()=>ask('block',user));
        row.append(person,status,activity,action);
        return row;
    }

    function complaint(r) {
        const card = el('article','report');
        const top = el('div','who');
        top.append(el('h3','','Жалоба №' + r.id + ' на @' + r.username),el('span','time',stamp(r.time)));
        const quote = el('div','quote',r.deleted ? 'Сообщение удалено' : r.content);
        if (r.file) quote.append(el('small','','Вложение · ' + r.file));
        if (r.sticker?.startsWith('/stickers/')) {
            const img = el('img','');
            img.src = r.sticker;
            img.alt = 'Стикер';
            quote.append(img);
        }
        const reason = el('p','');
        reason.append(el('strong','','@' + r.reporter + ' — '),r.reason);
        const actions = el('div','actions');
        const target = data.users.find(u=>u.id===r.targetId);
        actions.append(button('Отклонить','secondary',()=>ask('dismiss',r)),
            button('Подтвердить без блокировки','positive',()=>ask('approve',r)));
        if (target && !target.blocked) actions.append(button('Заблокировать','block',()=>ask('block',r)));
        card.append(top,el('small','',target?.blocked ? 'Автор уже заблокирован' : 'Сообщение пользователя'),quote,reason,actions);
        return card;
    }

    function logEntry(item) {
        const entry = el('article','entry');
        const details = el('div','');
        details.append(el('strong','',item.details),el('small','','@' + item.admin + ' → @' + item.username));
        if (item.reason) details.append(el('p','',item.reason));
        entry.append(icon(item.action==='BLOCK' ? 'ban' : 'shield'), details,el('span','time',stamp(item.time)));
        return entry;
    }
    function matches(item) {
        if (filter==='online' && !item.online || filter==='blocked' && !item.blocked) return false;
        if (filter==='blocks' && !['BLOCK','UNBLOCK'].includes(item.action)) return false;
        if (filter==='reviews' && !item.details?.startsWith('Жалоба №')) return false;
        const term = search.value.trim().toLowerCase().replace(/^@/,'');
        return [item.username,item.displayName,item.id,item.reason,item.content,item.reporter,item.admin,item.details]
            .some(v => v != null && String(v).toLowerCase().includes(term));
    }
    function render() {
        for (const item of $('filters').children) item.setAttribute('aria-pressed',String(item.dataset.filter===filter));
        if (!data) return;
        const items = data[section].filter(matches);
        page = Math.max(0, Math.min(page, Math.ceil(items.length / perPage)-1));
        const start = page * perPage;
        const end = Math.min(start + perPage,items.length);
        const view = document.createDocumentFragment();
        if (!items.length) {
            const empty = el('div','empty');
            const pic = el('span','');
            const clear = !search.value && filter==='all';
            pic.append(icon(clear ? 'shield' : 'search'));
            const labels = {users:'Пользователей пока нет',reports:'Все жалобы рассмотрены',log:'Журнал пока пуст'};
            empty.append(pic,el('h3','',clear ? labels[section] : 'Ничего не найдено'));
            if (!clear) empty.append(button('Сбросить фильтры','positive',()=>navigate(section)));
            if (clear && section==='reports') empty.append(el('small','','Новые жалобы появятся здесь автоматически.'));
            view.append(empty);
        } else {
            if (section==='users') {
                const head = el('div','row head');
                for (const txt of ['Пользователь','Статус','Активность','Действие']) head.append(el('span','',txt));
                view.append(head);
            }
            const build = {users:account,reports:complaint,log:logEntry}[section];
            items.slice(start,end).forEach(item=>view.append(build(item)));
        }
        rows.replaceChildren(view);
        $('range').textContent = (start+1)+'–'+end+' из '+items.length;
        $('previous').disabled = page===0;
        $('next').disabled = end===items.length;
        document.querySelector('.pager').hidden = items.length <= perPage;
    }

    async function request(path, fields) {
        const response = await fetch('/api/admin/'+path, fields ? {
            method:'POST', headers:{'X-Fluppy-Admin':'1'}, body:new URLSearchParams(fields)
        } : {cache:'no-store'});
        if ([401,403].includes(response.status)) {
            location.replace('/');
            throw new Error('Войдите как администратор');
        }
        if (response.status===409) throw new Error('Статус уже изменился. Закройте окно и обновите список.');
        if (!response.ok) throw new Error('Не удалось выполнить запрос. Попробуйте ещё раз.');
        return response.json();
    }
    async function refresh(force=false) {
        const current = ++version;
        $('refresh').disabled = true;
        try {
            const [users,reports,log] = await Promise.all(['users','reports','log'].map(key=>request(key)));
            if (current!==version) return;
            const next = {users,reports,log};
            const changed = force || JSON.stringify(data)!==JSON.stringify(next);
            data = next;
            $('updated').textContent='Обновлено в '+new Date().toLocaleTimeString('ru-RU');
            $('error').hidden = true;
            if (!changed) return;
            $('total').textContent = users.length;
            $('online').textContent = users.filter(u=>u.online).length;
            $('blocked').textContent = users.filter(u=>u.blocked).length;
            $('pending').textContent = $('badge').textContent = reports.length;
            $('badge').hidden = !reports.length;
            render();
        } catch(e) {
            if (current!==version) return;
            $('updated').textContent = 'Нет обновлений';
            $('error').hidden = false;
            $('error').textContent = e.message;
        } finally {
            if (current===version) $('refresh').disabled = false;
        }
    }

    const duration = $('duration');
    function syncDuration() {
        $('days').disabled = $('custom').hidden = $('period').hidden || duration.value!=='custom';
    }
    duration.onchange = syncDuration;
    let task;
    function ask(kind, item) {
        const report = section==='reports';
        task = {kind,item,report};
        const block = kind==='block';
        const title = {block:'Заблокировать',unblock:'Разблокировать',approve:'Подтвердить',dismiss:'Отклонить'}[kind];
        $('decision').reset();
        $('modalTitle').textContent = title + (['approve','dismiss'].includes(kind) ? ' жалобу?' : ' пользователя?');
        const effects = {
            block:'Все активные сеансы завершатся. Вход будет недоступен на выбранный срок.',
            unblock:'Пользователь сможет войти снова.',
            approve:'Жалоба будет закрыта без изменения доступа к аккаунту.',
            dismiss:'Жалоба будет отклонена. Доступ к аккаунту не изменится.'
        };
        $('description').textContent=(report ? 'Жалоба №'+item.id+' · ' : '') + '@'+item.username+'. '+effects[kind];
        $('period').hidden = !block;
        syncDuration();
        $('noteLabel').textContent = block ? 'Причина блокировки' : 'Комментарий (необязательно)';
        $('note').required = block;
        $('issue').hidden = true;
        $('confirm').className = block ? 'danger' : '';
        $('confirm').textContent = title;
        dialog.showModal();
    }
    $('cancel').onclick = $('close').onclick = () => dialog.close();
    dialog.oncancel = e=>{ if ($('confirm').disabled) e.preventDefault(); };
    $('decision').onsubmit = async event => {
        event.preventDefault();
        if ($('confirm').disabled) return;
        const {item,kind,report} = task;
        const fields = {reason:$('note').value.trim()};
        const path = report ? 'reports/'+item.id+'/decide' : 'users/'+item.id+'/'+kind;
        let decision = kind;
        if (kind==='block') {
            if (!fields.reason) {
                $('issue').textContent='Укажите причину блокировки';
                $('issue').hidden=false;
                return;
            }
            fields.type = duration.value==='forever' ? 'permanent' : 'temporary';
            if (fields.type==='temporary') fields.days = duration.value==='custom' ? $('days').value : duration.value;
            decision='block_'+fields.type;
        }
        if (report) fields.decision = decision;
        $('confirm').disabled = $('close').disabled = $('cancel').disabled = true;
        try {
            await request(path,fields);
            dialog.close();
            clearTimeout(toastTimer);
            $('toast').textContent = {block:'Пользователь заблокирован',unblock:'Блокировка снята',dismiss:'Жалоба отклонена',approve:'Жалоба подтверждена'}[kind];
            $('toast').hidden = false;
            toastTimer = setTimeout(()=>$('toast').hidden=true,3200);
            await refresh(true);
        } catch(e) {
            $('issue').textContent = e.message;
            $('issue').hidden = false;
        } finally {
            $('confirm').disabled = $('close').disabled = $('cancel').disabled = false;
        }
    };
    document.querySelectorAll('[data-section]').forEach(n=>n.onclick=()=>navigate(n.dataset.section));
    document.querySelectorAll('[data-scope]').forEach(n=>n.onclick=()=>n.dataset.scope==='reports' ? navigate('reports') : navigate('users',n.dataset.scope));
    $('previous').onclick=()=>{page--; render();};
    $('next').onclick=()=>{page++; render();};
    search.oninput=()=>{page=0; render();};
    $('refresh').onclick=()=>refresh(true);
    navigate('users');
    refresh();
    setInterval(()=>{if (!document.hidden && !dialog.open && !$('refresh').disabled) refresh();},15000);
    document.addEventListener('visibilitychange',()=>{if (!document.hidden && !dialog.open) refresh();});
})();
