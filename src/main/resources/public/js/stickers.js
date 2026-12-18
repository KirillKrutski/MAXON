function stickerPack(id, name, count) {
    return {
        name,
        stickers: Array.from({length: count}, (_, i) => ({
            src: '/stickers/' + id + '/' + String(i + 1).padStart(2, '0') + '.png',
            label: name + ' · ' + (i + 1)
        }))
    };
}

window.FLUPPY_STICKER_PACKS = [
    stickerPack('kittens', 'Котята', 21),
    stickerPack('vk', 'VK', 49),
    stickerPack('mix', 'Эмоции', 41)
];
