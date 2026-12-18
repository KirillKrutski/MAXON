// Вложения редактора сообщений. Отправкой и привязкой к чату управляет chat.js.
(() => {
    'use strict';
    const chat = document.getElementById('activeChat');
    const tools = document.getElementById('mediaTools');
    const preview = document.getElementById('mediaPreview');
    const input = document.getElementById('messageInput');
    const maxBytes = 10 * 1024 * 1024;
    let attachment = null;
    let objectURL = null;
    let busy = null;
    let disabled = false;

    const paths = {
        file: 'M20 11 11 20a6 6 0 0 1-8-9l9-9a4 4 0 0 1 6 6L9 17a2 2 0 0 1-3-3l8-8',
        sticker: 'M21 13V8a5 5 0 0 0-5-5H8a5 5 0 0 0-5 5v8a5 5 0 0 0 5 5h5m8-8-8 8v-4a4 4 0 0 1 4-4zM8 9v1m6-1v1m-6 3a4 4 0 0 0 3 1.5',
        voice: 'M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0zM5 10v1a7 7 0 0 0 14 0v-1m-7 8v4m-3 0h6',
        close: 'M6 6 18 18M6 18 18 6',
    };

    function iconButton(icon, label, action) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'media-icon';
        button.title = label;
        button.setAttribute('aria-label', label);
        button.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="' + paths[icon] + '"/></svg>';
        button.addEventListener('click', action);
        return button;
    }

    function label(text, style) {
        const span = document.createElement('span');
        span.className = style;
        span.textContent = text;
        return span;
    }

    const picker = document.createElement('input');
    picker.type = 'file';
    picker.id = 'fileUpload';
    picker.hidden = true;
    const attach = iconButton('file', 'Прикрепить файл', () => picker.click());
    const sticker = iconButton('sticker', 'Стикеры', toggleStickers);
    const mic = iconButton('voice', 'Записать голосовое сообщение', record);
    const dismiss = iconButton('close', 'Убрать вложение', () => {
        clear();
        input.focus();
    });
    const panel = document.createElement('section');
    panel.id = 'stickerPanel';
    panel.hidden = true;
    panel.setAttribute('aria-label', 'Стикеры');
    sticker.setAttribute('aria-controls', panel.id);
    sticker.setAttribute('aria-expanded', 'false');
    tools.append(attach, picker, sticker, panel, mic);
    preview.hidden = true;

    function syncButtons() {
        for (const button of [attach, mic, sticker]) {
            button.disabled = disabled || !!busy || !!attachment;
        }
        dismiss.disabled = disabled;
        if (sticker.disabled) closeStickers();
    }

    function show(...items) {
        const cancel = busy ? 'Отменить' : attachment ? 'Убрать вложение' : 'Закрыть';
        dismiss.title = cancel;
        dismiss.setAttribute('aria-label', cancel);
        preview.replaceChildren(...items, dismiss);
        preview.hidden = false;
        syncButtons();
    }

    function release(task) {
        clearInterval(task.timer);
        if (task.recorder?.state === 'recording') task.recorder.stop();
        task.stream?.getTracks().forEach(track => track.stop());
    }

    function clear() {
        // Отложенный ответ микрофона не должен добавлять файл уже в другой чат.
        const task = busy;
        busy = null;
        if (task) release(task);
        attachment = null;
        if (objectURL) URL.revokeObjectURL(objectURL);
        objectURL = null;
        picker.value = '';
        preview.replaceChildren();
        preview.hidden = true;
        closeStickers();
        syncButtons();
    }

    function error(message) {
        clear();
        const text = label(message, 'media-error');
        text.setAttribute('role', 'alert');
        show(text);
    }

    function stage(file, voice = false) {
        clear();
        if (!file.size) return error('Пустой файл. Выберите другой.');
        if (file.size > maxBytes) return error('Файл больше 10 МБ. Выберите файл поменьше.');
        attachment = {file, voice};
        const name = label(voice ? 'Голосовое сообщение' : file.name, 'media-name');
        name.title = file.name;
        const size = file.size < 1024 ? file.size + ' Б' :
            file.size < 1024 * 1024 ? Math.ceil(file.size / 1024) + ' КБ' :
                (file.size / 1024 / 1024).toFixed(1).replace('.', ',') + ' МБ';
        const info = document.createElement('div');
        info.className = 'media-description';
        info.append(name, label(size, 'media-size'));
        const items = [info];
        if (voice || /^image\/(png|jpeg|gif|webp|avif|bmp)$/i.test(file.type)) {
            const media = document.createElement(voice ? 'audio' : 'img');
            media.src = objectURL = URL.createObjectURL(file);
            if (voice) {
                media.controls = true;
                media.setAttribute('aria-label', 'Прослушать запись');
                items.push(media);
            } else {
                media.alt = '';
                items.unshift(media);
            }
        }
        show(...items);
        input.focus();
    }

    function choose(files) {
        if (!files.length || attach.disabled) return;
        if (files.length > 1) return error('За раз можно прикрепить один файл.');
        stage(files[0]);
    }

    picker.addEventListener('change', () => choose(picker.files));
    input.addEventListener('paste', event => {
        const files = event.clipboardData?.files;
        if (!files?.length) return;
        event.preventDefault();
        choose(files);
    });

    chat.addEventListener('dragover', event => {
        if (!event.dataTransfer.types.includes('Files')) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = attach.disabled ? 'none' : 'copy';
        chat.classList.toggle('media-dragging', !attach.disabled);
    });
    chat.addEventListener('dragleave', event => {
        if (!chat.contains(event.relatedTarget)) chat.classList.remove('media-dragging');
    });
    chat.addEventListener('drop', event => {
        chat.classList.remove('media-dragging');
        if (!event.dataTransfer.types.includes('Files')) return;
        event.preventDefault();
        choose(event.dataTransfer.files);
    });

    async function record() {
        if (mic.disabled) return;
        if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {
            return error('Запись недоступна. Откройте чат на localhost или по HTTPS в браузере с поддержкой записи.');
        }
        const task = {};
        busy = task;
        show(label('Ожидание доступа к микрофону…', 'media-description'));
        try {
            task.stream = await navigator.mediaDevices.getUserMedia({audio: true});
            if (task !== busy) return release(task);
            const mimeType = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/ogg;codecs=opus']
                .find(type => MediaRecorder.isTypeSupported(type));
            if (!mimeType) return error('Браузер не поддерживает доступные форматы записи.');
            const recorder = task.recorder = new MediaRecorder(task.stream, {mimeType});
            const chunks = [];
            let bytes = 0;
            recorder.ondataavailable = ({data}) => {
                if (busy !== task || !data.size) return;
                bytes += data.size;
                if (bytes > maxBytes) return error('Запись превысила 10 МБ. Запишите более короткое сообщение.');
                chunks.push(data);
            };
            recorder.onerror = () => {
                if (busy === task) error('Ошибка микрофона. Попробуйте записать сообщение ещё раз.');
            };
            recorder.onstop = () => {
                if (busy !== task) return;
                if (!bytes) return error('Звук не записался. Попробуйте ещё раз.');
                const type = mimeType.split(';')[0];
                stage(new File(chunks, 'voice-' + Date.now() + '.' + type.split('/')[1], {type}), true);
            };
            const elapsed = label('00:00', 'media-timer');
            const finish = document.createElement('button');
            finish.type = 'button';
            finish.className = 'media-finish';
            finish.textContent = 'Остановить';
            finish.addEventListener('click', () => {
                if (busy === task && recorder.state === 'recording') {
                    finish.disabled = true;
                    recorder.stop();
                }
            });
            recorder.start(1000);
            const start = Date.now();
            task.timer = setInterval(() => {
                const seconds = Math.floor((Date.now() - start) / 1000);
                elapsed.textContent = [Math.floor(seconds / 60), seconds % 60]
                    .map(num => String(num).padStart(2, '0')).join(':');
            }, 500);
            show(label('Запись', 'media-recording'), elapsed, finish);
            finish.focus();
        } catch (reason) {
            if (busy !== task) return;
            error(reason.name === 'NotAllowedError' ? 'Разрешите доступ к микрофону в настройках сайта.' :
                'Не удалось начать запись. Проверьте подключение микрофона.');
        }
    }

    function closeStickers() {
        panel.hidden = true;
        sticker.setAttribute('aria-expanded', 'false');
    }

    function buildStickerPanel() {
        const tabs = document.createElement('div');
        tabs.className = 'media-packs';
        const grids = document.createElement('div');
        grids.className = 'media-grids';
        panel.append(tabs, grids);
        for (const pack of window.FLUPPY_STICKER_PACKS) {
            const tab = document.createElement('button');
            tab.type = 'button';
            tab.textContent = pack.name;
            tab.title = pack.name + ' · ' + pack.stickers.length;
            tabs.append(tab);

            const grid = document.createElement('div');
            grid.className = 'media-pack';
            grid.setAttribute('aria-label', pack.name);
            grids.append(grid);
            tab.addEventListener('click', () => {
                for (const other of tabs.children) other.setAttribute('aria-pressed', String(other === tab));
                for (const other of grids.children) other.hidden = other !== grid;
            });
            grid.hidden = tabs.children.length > 1;
            tab.setAttribute('aria-pressed', String(!grid.hidden));
            for (const item of pack.stickers) {
                const button = document.createElement('button');
                button.type = 'button';
                button.title = 'Отправить стикер «' + item.label + '»';
                const img = document.createElement('img');
                img.loading = 'lazy';
                img.decoding = 'async';
                img.draggable = false;
                img.src = item.src;
                img.alt = item.label;
                button.append(img);
                button.addEventListener('click', () => {
                    if (sticker.disabled) return;
                    closeStickers();
                    sendSticker(item.src);
                });
                grid.append(button);
            }
        }
    }

    function toggleStickers() {
        if (!panel.hidden) return closeStickers();
        if (!panel.childElementCount) buildStickerPanel();
        panel.hidden = false;
        sticker.setAttribute('aria-expanded', 'true');
    }

    document.addEventListener('click', event => {
        if (!panel.contains(event.target) && !sticker.contains(event.target)) closeStickers();
    });
    document.addEventListener('keydown', event => {
        if (event.key === 'Escape' && !panel.hidden) {
            closeStickers();
            sticker.focus();
        }
    });
    window.addEventListener('pagehide', clear);
    window.chatMedia = {
        getFile: () => attachment?.file ?? null,
        isVoice: () => attachment?.voice ?? false,
        isBusy: () => !!busy || disabled,
        clear,
        setDisabled(value) {
            disabled = value;
            syncButtons();
        }
    };
})();
